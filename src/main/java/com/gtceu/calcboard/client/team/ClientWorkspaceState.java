package com.gtceu.calcboard.client.team;

import com.gtceu.calcboard.client.gui.BoardScreen;

import com.gtceu.calcboard.api.storage.BlueprintCodec;
import com.gtceu.calcboard.api.storage.BoardPage;
import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.client.gui.widget.BoardToast;
import com.gtceu.calcboard.network.NetworkHandler;
import com.gtceu.calcboard.network.packet.c2s.UpdatePageSettingsPacket;
import com.gtceu.calcboard.network.packet.s2c.S2CWorkspaceWriteResult;
import com.gtceu.calcboard.network.packet.c2s.C2SUpdateWorkspaceMetadataPacket;
import com.gtceu.calcboard.network.packet.s2c.S2CBroadcastPresencePacket;
import com.gtceu.calcboard.api.team.CommitLogEntry;
import com.gtceu.calcboard.api.team.TeamWorkspacePage;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import net.minecraft.nbt.CompoundTag;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nonnull;

/**
 * Client-side singleton maintaining the current team workspace state, remote page caches, active locks, and presence.
 */
public class ClientWorkspaceState implements com.gtceu.calcboard.api.storage.IWorkspacePageHandler {

    public enum WorkspaceMode {
        LOCAL,
        TEAM
    }

    private static ClientWorkspaceState instance;

    private WorkspaceMode currentMode = WorkspaceMode.LOCAL;
    private UUID currentTeamId = null;
    private String currentTeamName = "Team Workspace";
    private int globalRevision = 1;
    private String activeTeamPageId = "page_main";

    private final Map<String, TeamWorkspacePage> remotePages = new LinkedHashMap<>();
    private final Map<String, FlowGraph> teamGraphs = new ConcurrentHashMap<>();
    private final List<CommitLogEntry> commitHistory = new ArrayList<>();
    private final List<S2CBroadcastPresencePacket.MemberPresence> activePresence = new ArrayList<>();
    private final Map<String, Boolean> myHeldLocks = new ConcurrentHashMap<>();
    private final Map<String, TeamPageViewport> pageViewports = new ConcurrentHashMap<>();
    private final Map<String, PendingSettings> pendingSettings = new ConcurrentHashMap<>();

    private boolean serverSupported = false;

    public record TeamPageViewport(double panX, double panY, double zoom) {}
    private record Settings(byte tier, boolean hatches) {
        static Settings of(TeamWorkspacePage page) {
            return new Settings(page.getDefaultVoltageTierOrdinal(), page.isAutoEquipEnergyHatches());
        }
    }
    private record PendingSettings(UUID id, Settings previous, Settings submitted) {}

    private ClientWorkspaceState() {}

    public static synchronized ClientWorkspaceState getInstance() {
        if (instance == null) {
            instance = new ClientWorkspaceState();
            com.gtceu.calcboard.api.storage.WorkspacePageRegistry.registerCollaborativeHandler(instance);
        }
        return instance;
    }

    public boolean isServerSupported() {
        return serverSupported;
    }

    public void setServerSupported(boolean serverSupported) {
        this.serverSupported = serverSupported;
    }

    public boolean isCollaborationEnabled() {
        if (serverSupported) {
            return true;
        }
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc != null && (mc.getCurrentServer() != null || (mc.getConnection() != null && !mc.hasSingleplayerServer()))) {
            return true;
        }
        return currentTeamId != null;
    }

    public WorkspaceMode getCurrentMode() {
        return currentMode;
    }

    private record PageKey(UUID team, String page) {}
    private record Submission(UUID id, byte[] bytes) {}
    private record SaveNotice(PageKey page, String message, String title) {}

    // Drafts outlive remote cache invalidation. Only a matching acknowledgement advances the base.
    private static final class Draft {
        final FlowGraph graph;
        int base;
        Submission pending;
        boolean editedSinceSend;
        boolean saveAgain;

        Draft(FlowGraph graph, int base) {
            this.graph = graph;
            this.base = base;
        }
    }

    private final Map<PageKey, Draft> drafts = new HashMap<>();
    private final Map<UUID, SaveNotice> saveNotices = new HashMap<>();

    public void saveToTeam(String id, String title, FlowGraph graph, String message, String successKey) {
        TeamWorkspacePage page = getRemotePage(id);
        if (currentTeamId == null) {
            BoardToast.show("gui.gtcalcboard.error.access_denied");
            return;
        }
        UUID request;
        if (isTeamMode() && id.equals(getActiveTeamPageId())) {
            if (isPageLoading(id)) return;
            if (!isPageDirty(id)) markPageDirty(id);
            request = submitDraft(id, message);
            if (request == null) return;
        } else {
            byte[] bytes = BlueprintCodec.compressTag(graph.serializeNBT());
            if (bytes.length == 0) {
                BoardToast.show("gui.gtcalcboard.error.generic");
                return;
            }
            request = ClientChunkedStreamHelper.commitPageSafely(currentTeamId, id, title,
                    page == null ? 0 : page.getPageRevision(), message, bytes, graph.getNodes().size(), 0, 0);
        }
        saveNotices.put(request, new SaveNotice(key(id), successKey, title));
    }

    private PageKey key(String pageId) {
        return new PageKey(currentTeamId, pageId);
    }

    public void markPageDirty(String pageId) {
        if (pageId == null) return;
        Draft draft = drafts.get(key(pageId));
        if (draft == null) {
            TeamWorkspacePage page = getRemotePage(pageId);
            drafts.put(key(pageId), new Draft(getTeamGraph(pageId), page == null ? 1 : page.getPageRevision()));
        } else {
            draft.editedSinceSend = true;
        }
    }

    public boolean isPageDirty(String pageId) {
        return drafts.containsKey(key(pageId));
    }

    UUID pendingCommitId(String pageId) {
        Draft draft = drafts.get(key(pageId));
        return draft == null || draft.pending == null ? null : draft.pending.id();
    }

    private UUID submitDraft(String pageId, String message) {
        Draft draft = drafts.get(key(pageId));
        TeamWorkspacePage page = getRemotePage(pageId);
        if (draft == null || page == null || currentTeamId == null) return null;
        if (draft.pending != null || pendingSettings.containsKey(pageId)) {
            draft.saveAgain = true;
            return null;
        }
        byte[] data = BlueprintCodec.compressTag(draft.graph.serializeNBT());
        if (data.length == 0) {
            BoardToast.show("gui.gtcalcboard.error.generic");
            return null;
        }
        UUID id = ClientChunkedStreamHelper.commitPageSafely(currentTeamId, pageId, page.getTitle(),
                page.getFolderPath(), page.getPageType().name(), page.getParentPageId(), page.getParentModuleNodeId(),
                draft.base, message, data, draft.graph.getNodes().size(), 0, 0);
        draft.pending = new Submission(id, data);
        draft.editedSinceSend = false;
        draft.saveAgain = false;
        return id;
    }

    public boolean finishCommit(S2CWorkspaceWriteResult result) {
        String id = result.pageId();
        if (!result.teamId().equals(currentTeamId)) return false;
        SaveNotice notice = saveNotices.get(result.requestId());
        if (notice != null && notice.page().equals(key(id))) {
            saveNotices.remove(result.requestId());
            if (result.errorKey().isEmpty()) BoardToast.show(notice.message(), notice.title());
        }
        if (!result.requestId().equals(pendingCommitId(id))) return false;
        Draft draft = drafts.get(key(id));
        Submission sent = draft.pending;
        draft.pending = null;
        if (!result.errorKey().isEmpty()) {
            draft.saveAgain = false;
            return true;
        }
        int revision = result.revision();
        draft.base = revision;
        TeamWorkspacePage page = getRemotePage(id);
        if (page != null && page.getPageRevision() <= revision) {
            page.setPageRevision(revision);
            page.setCompressedGraphData(sent.bytes());
            teamGraphs.put(id, draft.graph);
            cachedRevisions.put(id, revision);
        }
        // A drag can continue after its initial permission check without another dirty notification.
        if (!draft.editedSinceSend && draft.graph.serializeNBT().equals(BlueprintCodec.decompressTag(sent.bytes()))) {
            drafts.remove(key(id));
            if (page != null && page.getPageRevision() > revision) requestPageDataIfNeeded(id);
        } else if (draft.saveAgain) {
            submitDraft(id, "Auto-saved changes");
        }
        return true;
    }

    public @Nonnull UUID resolvePacketTeamId() {
        UUID teamId = getCurrentTeamId();
        if (teamId != null) return teamId;
        var mc = net.minecraft.client.Minecraft.getInstance();
        var player = mc == null ? null : mc.player;
        return player != null ? player.getUUID() : UUID.randomUUID();
    }

    public void updateWorkspaceMetadata(C2SUpdateWorkspaceMetadataPacket.Operation operation, String target, String value) {
        if (operation == null || target == null || value == null || target.length() > 256 || value.length() > 256) {
            BoardToast.show("gui.gtcalcboard.toast.error", net.minecraft.network.chat.Component.translatable("gui.gtcalcboard.error.generic").getString());
            return;
        }
        NetworkHandler.sendToServer(new C2SUpdateWorkspaceMetadataPacket(resolvePacketTeamId(), operation, target, value));
    }

    public void releaseCurrentLockIfHeld() {
        String activePageId = getActiveTeamPageId();
        if (activePageId != null && doesHoldLock(activePageId)) {
            UUID teamId = resolvePacketTeamId();
            com.gtceu.calcboard.network.NetworkHandler.sendToServer(new com.gtceu.calcboard.network.packet.c2s.C2SReleaseLockPacket(teamId, activePageId));
            setLockHeld(activePageId, false);
        }
    }

    public void autoCommitAndRelease() {
        String pageId = getActiveTeamPageId();
        if (isPageDirty(pageId)) {
            submitDraft(pageId, "Auto-saved changes");
            setLockHeld(pageId, false);
        } else {
            releaseCurrentLockIfHeld();
        }
    }

    public void setCurrentMode(WorkspaceMode currentMode) {
        if (this.currentMode != currentMode) {
            if (this.currentMode == WorkspaceMode.TEAM) {
                releaseCurrentLockIfHeld();
            }
            this.currentMode = currentMode;
        }
    }

    public boolean isTeamMode() {
        return currentMode == WorkspaceMode.TEAM;
    }

    public UUID getCurrentTeamId() {
        return currentTeamId;
    }

    public void setCurrentTeamId(UUID currentTeamId) {
        if (this.currentTeamId != null && !this.currentTeamId.equals(currentTeamId)) {
            // A reply for the old team may never arrive. Keep its draft retryable on return.
            for (Draft draft : drafts.values()) {
                draft.pending = null;
                draft.saveAgain = false;
            }
            saveNotices.clear();
            teamGraphs.clear();
            cachedRevisions.clear();
            remotePages.clear();
            loadingPages.clear();
            pendingSettings.clear();
            myHeldLocks.clear();
        }
        this.currentTeamId = currentTeamId;
    }

    public String getCurrentTeamName() {
        return currentTeamName;
    }

    public void setCurrentTeamName(String currentTeamName) {
        this.currentTeamName = currentTeamName;
    }

    public int getGlobalRevision() {
        return globalRevision;
    }

    public void setGlobalRevision(int globalRevision) {
        this.globalRevision = globalRevision;
    }

    public String getActiveTeamPageId() {
        return activeTeamPageId != null ? activeTeamPageId : "page_main";
    }

    public void setActiveTeamPageId(String activeTeamPageId) {
        if (activeTeamPageId != null && !activeTeamPageId.equals(this.activeTeamPageId)) {
            releaseCurrentLockIfHeld();
            this.activeTeamPageId = activeTeamPageId;
            requestPageDataIfNeeded(activeTeamPageId);
        }
    }

    public TeamPageViewport getPageViewport(String pageId) {
        if (pageId == null) pageId = getActiveTeamPageId();
        return pageViewports.get(pageId);
    }

    public void setPageViewport(String pageId, double panX, double panY, double zoom) {
        if (pageId == null) pageId = getActiveTeamPageId();
        if (pageId != null) {
            pageViewports.put(pageId, new TeamPageViewport(panX, panY, zoom));
        }
    }

    public Collection<TeamWorkspacePage> getRemotePages() {
        if (remotePages.isEmpty()) {
            TeamWorkspacePage defaultPage = new TeamWorkspacePage("page_main", "Main Workspace");
            remotePages.put("page_main", defaultPage);
            teamGraphs.put("page_main", new FlowGraph());
        }
        return remotePages.values();
    }

    public TeamWorkspacePage getRemotePage(String pageId) {
        return remotePages.get(pageId);
    }

    public List<BoardPage> getTeamPagesAsBoardPages() {
        List<BoardPage> list = new ArrayList<>();
        for (TeamWorkspacePage tp : getRemotePages()) {
            if (tp == null || tp.getPageId() == null) continue;
            list.add(createBoardPageFromTeamPage(tp));
        }
        return list;
    }

    public BoardPage getTeamPageAsBoardPage(String pageId) {
        if (pageId == null) return null;
        TeamWorkspacePage tp = getRemotePage(pageId);
        if (tp == null) return null;
        return createBoardPageFromTeamPage(tp);
    }

    private BoardPage createBoardPageFromTeamPage(TeamWorkspacePage tp) {
        FlowGraph graph = getTeamGraph(tp.getPageId());
        BoardPage bp = new BoardPage(tp.getPageId(), tp.getTitle(), graph);
        bp.setPageType(tp.getPageType());
        bp.setParentPageId(tp.getParentPageId());
        bp.setParentModuleNodeId(tp.getParentModuleNodeId());
        if (tp.getDefaultVoltageTierOrdinal() >= 0 && tp.getDefaultVoltageTierOrdinal() < GTVoltageTier.values().length) {
            bp.setDefaultVoltageTier(GTVoltageTier.values()[tp.getDefaultVoltageTierOrdinal()]);
        } else {
            bp.setDefaultVoltageTier(null);
        }
        bp.setAutoEquipEnergyHatches(tp.isAutoEquipEnergyHatches());
        String folder = tp.getFolderPath();
        String title = tp.getTitle();
        if ((folder == null || folder.isEmpty()) && title != null && title.contains("/")) {
            int lastSlash = title.lastIndexOf('/');
            folder = title.substring(0, lastSlash).trim();
            String simpleName = title.substring(lastSlash + 1).trim();
            bp.setName(simpleName);
            bp.setFolderPath(folder);
        } else {
            bp.setName(title);
            bp.setFolderPath(folder != null ? folder : "");
        }
        return bp;
    }

    public void syncPageSettingsIfTeamMode(BoardPage page) {
        if (!isTeamMode() || currentTeamId == null || page == null) return;
        TeamWorkspacePage remote = getRemotePage(page.getId());
        if (remote == null) return;
        Settings previous = Settings.of(remote);
        byte tier = (byte) (page.getDefaultVoltageTier() == null ? -1 : page.getDefaultVoltageTier().ordinal());
        remote.applySettings(tier, page.isAutoEquipEnergyHatches());
        if (!pendingSettings.containsKey(page.getId())) sendSettings(remote, previous);
    }

    private void sendSettings(TeamWorkspacePage page, Settings previous) {
        var packet = new UpdatePageSettingsPacket(currentTeamId, page.getPageId(), page.getPageRevision(),
                page.getDefaultVoltageTierOrdinal(), page.isAutoEquipEnergyHatches());
        pendingSettings.put(page.getPageId(), new PendingSettings(packet.getRequestId(), previous, Settings.of(page)));
        NetworkHandler.sendToServer(packet);
    }

    public UUID pendingSettingsId(String id) {
        PendingSettings pending = pendingSettings.get(id);
        return pending == null ? null : pending.id();
    }

    public void rejectSettings(S2CWorkspaceWriteResult result) {
        String id = result.pageId();
        if (!result.teamId().equals(currentTeamId) || !result.requestId().equals(pendingSettingsId(id))) return;
        finishSettings(id, pendingSettings.get(id).previous());
    }

    public void confirmSettings(UpdatePageSettingsPacket packet) {
        String id = packet.getPageId();
        TeamWorkspacePage page = getRemotePage(id);
        int revision = packet.getExpectedRevision();
        if (page == null || !Objects.equals(currentTeamId, packet.getTeamId())) return;
        boolean ours = packet.getRequestId().equals(pendingSettingsId(id));
        if (!ours && revision < page.getPageRevision()) return;
        page.setPageRevision(Math.max(revision, page.getPageRevision()));
        // A consecutive settings revision carries the same graph.
        cachedRevisions.replace(id, revision - 1, revision);
        Draft draft = drafts.get(key(id));
        if (draft != null && draft.base == revision - 1) draft.base = revision;

        Settings confirmed = new Settings((byte) packet.getDefaultVoltageTierOrdinal(), packet.isAutoEquipEnergyHatches());
        PendingSettings pending = pendingSettings.get(id);
        if (pending != null && !ours) {
            pendingSettings.put(id, new PendingSettings(pending.id(), confirmed, pending.submitted()));
            return;
        }
        finishSettings(id, confirmed);
    }

    private void finishSettings(String id, Settings confirmed) {
        PendingSettings pending = pendingSettings.remove(id);
        TeamWorkspacePage page = getRemotePage(id);
        if (page == null) return;
        if (pending != null && !pending.submitted().equals(Settings.of(page))) {
            sendSettings(page, confirmed);
            return;
        }
        page.applySettings(confirmed.tier(), confirmed.hatches());
        Draft draft = drafts.get(key(id));
        if (draft != null && draft.saveAgain && draft.pending == null) submitDraft(id, "Auto-saved changes");
    }

    public Set<String> getPendingSnapshotPageIds() {
        return new HashSet<>(pendingSettings.keySet());
    }

    public BoardPage getActiveBoardPage() {
        return isTeamMode()
                ? getTeamPageAsBoardPage(getActiveTeamPageId())
                : com.gtceu.calcboard.api.storage.BoardManager.getInstance().getActivePage();
    }

    public static BoardPage resolveActiveWorkspacePage(String pageId) {
        return com.gtceu.calcboard.api.storage.WorkspacePageRegistry.resolvePage(pageId);
    }

    public FlowGraph getActiveTeamGraph() {
        return getTeamGraph(getActiveTeamPageId());
    }

    private FlowGraph cachedGraph(String pageId) {
        Draft draft = drafts.get(key(pageId));
        return draft != null ? draft.graph : teamGraphs.get(pageId);
    }

    public FlowGraph getTeamGraph(String pageId) {
        if (pageId == null) pageId = getActiveTeamPageId();
        FlowGraph g = cachedGraph(pageId);
        if (g == null) {
            TeamWorkspacePage p = remotePages.get(pageId);
            if (p != null && p.getCompressedGraphData() != null && p.getCompressedGraphData().length > 0) {
                try {
                    CompoundTag tag = BlueprintCodec.decompressTag(p.getCompressedGraphData());
                    g = FlowGraph.deserializeNBT(tag);
                    teamGraphs.put(pageId, g);
                } catch (Exception ignored) {}
            }
        }
        if (g == null) {
            g = new FlowGraph();
            teamGraphs.put(pageId, g);
        }
        return g;
    }

    private final Set<String> loadingPages = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Map<String, Integer> cachedRevisions = new ConcurrentHashMap<>();

    public boolean isPageLoading(String pageId) {
        return pageId != null && loadingPages.contains(pageId);
    }

    public boolean isPageLoaded(String pageId) {
        if (pageId == null) return false;
        TeamWorkspacePage page = remotePages.get(pageId);
        if (page == null) return false;
        Integer cachedRev = cachedRevisions.get(pageId);
        return teamGraphs.containsKey(pageId) && cachedRev != null && cachedRev == page.getPageRevision();
    }

    public void requestPageDataIfNeeded(String pageId) {
        if (pageId == null || isPageDirty(pageId) || !isCollaborationEnabled()) return;
        TeamWorkspacePage page = remotePages.get(pageId);
        int serverRev = (page != null) ? page.getPageRevision() : 0;
        Integer cachedRev = cachedRevisions.get(pageId);

        // Cache-Hit: if we already have the exact revision deserialized, skip network request
        if (cachedRev != null && cachedRev == serverRev && teamGraphs.containsKey(pageId)) {
            return;
        }

        loadingPages.add(pageId);
        com.gtceu.calcboard.network.NetworkHandler.sendToServer(
                new com.gtceu.calcboard.network.packet.c2s.C2SRequestPageDataPacket(pageId, cachedRev != null ? cachedRev : 0)
        );
    }

    public void applyPageData(String pageId, int revision, byte[] compressedNBT) {
        if (pageId == null) return;
        loadingPages.remove(pageId);

        TeamWorkspacePage page = remotePages.get(pageId);
        if (page != null && revision < page.getPageRevision()) return;
        if (isPageDirty(pageId)) return;
        if (page != null) {
            page.setPageRevision(revision);
            page.setCompressedGraphData(compressedNBT);
        }

        if (compressedNBT != null && compressedNBT.length > 0) {
            try {
                CompoundTag tag = BlueprintCodec.decompressTag(compressedNBT);
                teamGraphs.put(pageId, FlowGraph.deserializeNBT(tag));
                cachedRevisions.put(pageId, revision);
            } catch (Exception e) {
                teamGraphs.put(pageId, new FlowGraph());
                cachedRevisions.put(pageId, revision);
            }
        } else {
            teamGraphs.put(pageId, new FlowGraph());
            cachedRevisions.put(pageId, revision);
        }

        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc != null && mc.screen instanceof BoardScreen bs) {
            if (pageId.equals(activeTeamPageId)) {
                bs.rebuildWidgets();
                bs.markSummaryDirty();
            } else if (bs.getMultiblockBOMDialog() != null && bs.getMultiblockBOMDialog().isVisible()) {
                bs.getMultiblockBOMDialog().markDirty();
            }
        }
    }

    public void updateWorkspaceMeta(com.gtceu.calcboard.network.packet.s2c.S2CSyncWorkspaceMetaPacket packet) {
        serverSupported = true;
        UUID teamId = packet.getTeamId();
        if (teamId == null || (teamId.getMostSignificantBits() == 0L && teamId.getLeastSignificantBits() == 0L)) {
            setCurrentTeamId(null);
            setCurrentTeamName("Team Workspace");
            remotePages.clear();
            teamGraphs.clear();
            cachedRevisions.clear();
        } else {
            setCurrentTeamId(teamId);
            setCurrentTeamName(packet.getTeamName());
            setGlobalRevision(packet.getGlobalRevision());

            Set<String> newPageIds = new HashSet<>();
            for (var pm : packet.getPages()) {
                newPageIds.add(pm.getPageId());
                TeamWorkspacePage page = remotePages.get(pm.getPageId());
                if (page == null) {
                    page = new TeamWorkspacePage(pm.getPageId(), pm.getTitle(), pm.getRevision(), new byte[0]);
                    page.setFolderPath(pm.getFolderPath());
                    page.setPageType(com.gtceu.calcboard.api.storage.PageType.fromNameSafe(pm.getPageType(), com.gtceu.calcboard.api.storage.PageType.STANDARD));
                    page.setParentPageId(pm.getParentPageId());
                    page.setParentModuleNodeId(pm.getParentModuleNodeId());
                    remotePages.put(pm.getPageId(), page);
                } else {
                    page.setTitle(pm.getTitle());
                    page.setFolderPath(pm.getFolderPath());
                    page.setPageType(com.gtceu.calcboard.api.storage.PageType.fromNameSafe(pm.getPageType(), com.gtceu.calcboard.api.storage.PageType.STANDARD));
                    page.setParentPageId(pm.getParentPageId());
                    page.setParentModuleNodeId(pm.getParentModuleNodeId());
                    if (page.getPageRevision() < pm.getRevision()) {
                        // Invalidate cache when revision changed
                        teamGraphs.remove(pm.getPageId());
                        cachedRevisions.remove(pm.getPageId());
                        page.setCompressedGraphData(null);
                    }
                    page.setPageRevision(Math.max(page.getPageRevision(), pm.getRevision()));
                }
                page.setLockHolderUUID(pm.getLockHolderUUID());
                page.setLockHolderName(pm.getLockHolderName());
                page.setLockExpiresTimestamp(pm.getLockExpiresTimestamp());

                if (page.isLocked() && isCurrentPlayer(pm.getLockHolderUUID(), pm.getLockHolderName())) {
                    myHeldLocks.put(pm.getPageId(), true);
                } else if (!page.isLocked() || (pm.getLockHolderUUID() != null && !isCurrentPlayer(pm.getLockHolderUUID(), pm.getLockHolderName()))) {
                    myHeldLocks.remove(pm.getPageId());
                }
            }

            // Remove deleted pages
            remotePages.keySet().removeIf(pid -> !newPageIds.contains(pid) && !isPageDirty(pid));
            teamGraphs.keySet().removeIf(pid -> !newPageIds.contains(pid));
            cachedRevisions.keySet().removeIf(pid -> !newPageIds.contains(pid));

            if (!remotePages.containsKey(activeTeamPageId) && !remotePages.isEmpty()) {
                activeTeamPageId = remotePages.keySet().iterator().next();
            }

            // Auto fetch active page data if not cached
            requestPageDataIfNeeded(activeTeamPageId);
        }
    }

    public void updateRemotePages(List<TeamWorkspacePage> pages) {
        remotePages.clear();
        teamGraphs.clear();
        cachedRevisions.clear();
        if (pages != null && !pages.isEmpty()) {
            for (TeamWorkspacePage p : pages) {
                remotePages.put(p.getPageId(), p);
                if (p.isLocked() && isCurrentPlayer(p.getLockHolderUUID(), p.getLockHolderName())) {
                    myHeldLocks.put(p.getPageId(), true);
                }
                if (p.getCompressedGraphData() != null && p.getCompressedGraphData().length > 0) {
                    try {
                        CompoundTag tag = BlueprintCodec.decompressTag(p.getCompressedGraphData());
                        teamGraphs.put(p.getPageId(), FlowGraph.deserializeNBT(tag));
                        cachedRevisions.put(p.getPageId(), p.getPageRevision());
                    } catch (Exception e) {
                        teamGraphs.put(p.getPageId(), new FlowGraph());
                    }
                } else {
                    teamGraphs.put(p.getPageId(), new FlowGraph());
                }
            }
            if (!remotePages.containsKey(activeTeamPageId)) {
                activeTeamPageId = remotePages.keySet().iterator().next();
            }
        } else {
            TeamWorkspacePage defaultPage = new TeamWorkspacePage("page_main", "Main Workspace");
            remotePages.put("page_main", defaultPage);
            teamGraphs.put("page_main", new FlowGraph());
            activeTeamPageId = "page_main";
        }
    }

    public List<CommitLogEntry> getCommitHistory() {
        return Collections.unmodifiableList(commitHistory);
    }

    public void updateCommitHistory(List<CommitLogEntry> commits) {
        commitHistory.clear();
        if (commits != null) {
            commitHistory.addAll(commits);
        }
    }

    public List<S2CBroadcastPresencePacket.MemberPresence> getActivePresence() {
        return Collections.unmodifiableList(activePresence);
    }

    public void updatePresence(List<S2CBroadcastPresencePacket.MemberPresence> presence) {
        activePresence.clear();
        if (presence != null) {
            activePresence.addAll(presence);
        }
    }

    public String resolvePlayerName(UUID uuid) {
        if (uuid == null) return "Teammate";
        for (S2CBroadcastPresencePacket.MemberPresence m : activePresence) {
            if (uuid.equals(m.getPlayerUUID()) && m.getPlayerName() != null && !m.getPlayerName().isEmpty()) {
                return m.getPlayerName();
            }
        }
        return "Teammate";
    }

    public boolean isCurrentPlayer(UUID lockHolderUUID, String lockHolderName) {
        if (lockHolderUUID == null && (lockHolderName == null || lockHolderName.isEmpty())) {
            return false;
        }
        try {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            var player = mc == null ? null : mc.player;
            if (player != null) {
                UUID myUUID = player.getUUID();
                if (myUUID != null && myUUID.equals(lockHolderUUID)) {
                    return true;
                }
                String myName = player.getGameProfile().getName();
                return myName != null && !myName.isEmpty() && myName.equalsIgnoreCase(lockHolderName);
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public boolean doesHoldLock(String pageId) {
        if (Boolean.TRUE.equals(myHeldLocks.get(pageId))) {
            return true;
        }
        TeamWorkspacePage page = remotePages.get(pageId);
        if (page != null && page.isLocked() && isCurrentPlayer(page.getLockHolderUUID(), page.getLockHolderName())) {
            myHeldLocks.put(pageId, true);
            return true;
        }
        return false;
    }

    public void setLockHeld(String pageId, boolean held) {
        if (held) {
            myHeldLocks.put(pageId, true);
        } else {
            myHeldLocks.remove(pageId);
        }
    }

    public void addTeamPage(TeamWorkspacePage page, FlowGraph graph) {
        if (page == null) return;
        remotePages.put(page.getPageId(), page);
        if (graph != null) {
            teamGraphs.put(page.getPageId(), graph);
            cachedRevisions.put(page.getPageId(), page.getPageRevision());
        }
        markPageDirty(page.getPageId());

        if (isCollaborationEnabled()) submitDraft(page.getPageId(), "Created " + page.getTitle());
    }

    public void removeTeamPage(String pageId) {
        if (pageId == null) return;
        remotePages.remove(pageId);
        teamGraphs.remove(pageId);
        cachedRevisions.remove(pageId);
        drafts.remove(key(pageId));
        pendingSettings.remove(pageId);
        myHeldLocks.remove(pageId);
        pageViewports.remove(pageId);

        if (isCollaborationEnabled()) {
            UUID teamId = resolvePacketTeamId();
            com.gtceu.calcboard.network.NetworkHandler.sendToServer(
                    new com.gtceu.calcboard.network.packet.c2s.C2SDeleteTeamPagePacket(teamId, pageId)
            );
        }
    }

    public void restoreTeamPage(BoardPage page) {
        if (page == null) return;
        byte[] data = BlueprintCodec.compressTag(page.getGraph().serializeNBT());
        TeamWorkspacePage tp = new TeamWorkspacePage(page.getId(), page.getName(), page.getFolderPath(), 1, data);
        tp.setPageType(page.getPageType());
        tp.setParentPageId(page.getParentPageId());
        tp.setParentModuleNodeId(page.getParentModuleNodeId());
        addTeamPage(tp, page.getGraph());
    }

    @Override
    public boolean isApplicable(FlowGraph graph) {
        if (isTeamMode()) return true;
        if (graph == null) return false;
        if (getActiveTeamGraph() == graph) return true;
        for (TeamWorkspacePage tp : getRemotePages()) {
            if (cachedGraph(tp.getPageId()) == graph) {
                return true;
            }
        }
        return false;
    }

    @Override
    public BoardPage resolvePage(String pageId) {
        if (pageId == null || pageId.isEmpty()) return null;
        if (isTeamMode() || getRemotePage(pageId) != null) {
            return getTeamPageAsBoardPage(pageId);
        }
        return null;
    }

    @Override
    public BoardPage findPageForGraph(FlowGraph graph) {
        if (graph == null) return null;
        if (isTeamMode()) {
            for (TeamWorkspacePage tp : getRemotePages()) {
                if (cachedGraph(tp.getPageId()) == graph) {
                    return getTeamPageAsBoardPage(tp.getPageId());
                }
            }
            if (getActiveTeamGraph() == graph) {
                return getTeamPageAsBoardPage(getActiveTeamPageId());
            }
            return getTeamPageAsBoardPage(getActiveTeamPageId());
        }
        for (TeamWorkspacePage tp : getRemotePages()) {
            if (cachedGraph(tp.getPageId()) == graph) {
                return getTeamPageAsBoardPage(tp.getPageId());
            }
        }
        return null;
    }

    @Override
    public void addModuleSubPage(String subPageId, String title, FlowGraph subGraph, String parentPageId, String parentModuleNodeId) {
        TeamWorkspacePage subTeamPage = new TeamWorkspacePage(subPageId, title);
        subTeamPage.setPageType(com.gtceu.calcboard.api.storage.PageType.MODULE);
        subTeamPage.setParentPageId(parentPageId);
        subTeamPage.setParentModuleNodeId(parentModuleNodeId);
        byte[] compressed = BlueprintCodec.compressTag(subGraph.serializeNBT());
        subTeamPage.setCompressedGraphData(compressed);
        addTeamPage(subTeamPage, subGraph);
        if (parentPageId != null && !parentPageId.isEmpty()) {
            markPageDirty(parentPageId);
        }
    }

    @Override
    public void removeModuleSubPage(String subPageId) {
        if (subPageId == null || subPageId.isEmpty()) return;
        if (isTeamMode() || getRemotePage(subPageId) != null) {
            removeTeamPage(subPageId);
        } else {
            com.gtceu.calcboard.api.storage.BoardManager.getInstance().removePage(subPageId);
        }
    }

    @Override
    public void restoreModuleSubPage(BoardPage page) {
        if (page == null) return;
        if (isTeamMode()) {
            restoreTeamPage(page);
        } else {
            if (com.gtceu.calcboard.api.storage.BoardManager.getInstance().getPage(page.getId()).isEmpty()) {
                com.gtceu.calcboard.api.storage.BoardManager.getInstance().getPageManager().addPage(page);
            }
        }
    }

    public void clear() {
        currentMode = WorkspaceMode.LOCAL;
        currentTeamId = null;
        currentTeamName = "Team Workspace";
        activeTeamPageId = "page_main";
        serverSupported = false;
        remotePages.clear();
        teamGraphs.clear();
        commitHistory.clear();
        activePresence.clear();
        myHeldLocks.clear();
        drafts.clear();
        saveNotices.clear();
        loadingPages.clear();
        cachedRevisions.clear();
        pageViewports.clear();
        pendingSettings.clear();
        ChunkedPayloadAssembler.clear();
        com.gtceu.calcboard.api.storage.WorkspacePageRegistry.registerCollaborativeHandler(this);
    }
}



