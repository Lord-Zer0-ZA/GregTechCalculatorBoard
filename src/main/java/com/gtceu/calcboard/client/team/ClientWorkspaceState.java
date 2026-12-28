package com.gtceu.calcboard.client.team;

import com.gtceu.calcboard.client.util.ClientSafetyHelper;
import com.gtceu.calcboard.client.gui.BoardScreen;

import com.gtceu.calcboard.api.solver.WorkspaceFlowCoordinator;
import com.gtceu.calcboard.api.storage.BlueprintCodec;
import com.gtceu.calcboard.api.storage.BoardPage;
import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.client.gui.widget.BoardToast;
import com.gtceu.calcboard.network.NetworkHandler;
import com.gtceu.calcboard.network.packet.c2s.C2SChunkedCommitPacket;
import com.gtceu.calcboard.network.packet.c2s.C2SDeleteTeamPagePacket;
import com.gtceu.calcboard.network.packet.c2s.UpdatePageSettingsPacket;
import com.gtceu.calcboard.network.packet.s2c.S2CWorkspaceWriteResult;
import com.gtceu.calcboard.network.packet.c2s.C2SUpdateWorkspaceMetadataPacket;
import com.gtceu.calcboard.network.packet.s2c.S2CBroadcastPresencePacket;
import com.gtceu.calcboard.api.team.CommitLogEntry;
import com.gtceu.calcboard.api.team.TeamWorkspacePage;
import com.gtceu.calcboard.api.team.TeamWorkspacePage.Settings;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import net.minecraft.nbt.CompoundTag;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import javax.annotation.Nonnull;

import static com.gtceu.calcboard.GregTechCalcBoard.LOGGER;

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
    // remotePages also retains drafts whose pages were deleted on the server.
    private Set<String> serverPageIds = Set.of();
    private final List<CommitLogEntry> commitHistory = new ArrayList<>();
    private final List<S2CBroadcastPresencePacket.MemberPresence> activePresence = new ArrayList<>();
    private final Map<String, Boolean> myHeldLocks = new ConcurrentHashMap<>();
    private final Map<String, TeamPageViewport> pageViewports = new ConcurrentHashMap<>();
    private final Map<String, PendingSettings> pendingSettings = new ConcurrentHashMap<>();

    private boolean serverSupported = false;

    public record TeamPageViewport(double panX, double panY, double zoom) {}
    private record PendingSettings(UUID id, Settings previous, Settings submitted) {}

    private final Consumer<C2SChunkedCommitPacket> sendChunk;

    ClientWorkspaceState(Consumer<C2SChunkedCommitPacket> sendChunk) {
        this.sendChunk = sendChunk;
    }

    public static synchronized ClientWorkspaceState getInstance() {
        if (instance == null) {
            instance = new ClientWorkspaceState(NetworkHandler::sendToServer);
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
        net.minecraft.client.Minecraft mc = ClientSafetyHelper.getMinecraftIfAvailable();
        if (mc != null && (mc.getCurrentServer() != null || (mc.getConnection() != null && !mc.hasSingleplayerServer()))) {
            return true;
        }
        return currentTeamId != null;
    }

    public WorkspaceMode getCurrentMode() {
        return currentMode;
    }

    private record PageKey(UUID team, String page) {}
    private record ModuleRemoval(FlowGraph graph, int revision) {}
    private record Submission(UUID id, byte[] bytes) {}
    private record SaveNotice(PageKey page, @Nonnull String message, String title) {}

    // Drafts outlive remote cache invalidation. Only a matching acknowledgement advances the base.
    private static final class Draft {
        final FlowGraph graph;
        int base;
        Submission pending;
        final Set<Map<String, ModuleRemoval>> moduleRemovals = new LinkedHashSet<>();
        boolean editedSinceSend;
        boolean saveAgain;

        Draft(FlowGraph graph, int base) {
            this.graph = graph;
            this.base = base;
        }
    }

    private final Map<PageKey, Draft> drafts = new HashMap<>();
    private final Map<UUID, SaveNotice> saveNotices = new HashMap<>();

    public record OverwriteTarget(UUID team, String id, String title, String folder, int revision, WorkspaceMode mode) {}

    public OverwriteTarget activeOverwriteTarget() {
        TeamWorkspacePage page = getRemotePage(getActiveTeamPageId());
        if (currentTeamId == null || page == null) return null;
        return new OverwriteTarget(currentTeamId, page.getPageId(), page.getTitle(), page.getFolderPath(),
                page.getPageRevision(), currentMode);
    }

    public boolean isOverwriteTargetCurrent(OverwriteTarget target) {
        // Metadata refreshes mutate the page in place, including renames without a revision bump.
        if (target == null || !target.equals(activeOverwriteTarget())) return false;
        return isTeamMode() ? isPageDirty(target.id()) || isPageLoaded(target.id()) : !isPageDirty(target.id());
    }

    public void overwriteTeamPage(OverwriteTarget target, FlowGraph graph, String message, @Nonnull String successKey) {
        if (!isOverwriteTargetCurrent(target)) {
            BoardToast.show("gui.gtcalcboard.toast.overwrite_cancelled");
            return;
        }
        saveToTeam(target.id(), target.title(), graph, message, successKey);
    }

    public void saveToTeam(String id, String title, FlowGraph graph, String message, @Nonnull String successKey) {
        TeamWorkspacePage page = getRemotePage(id);
        if (currentTeamId == null) {
            BoardToast.show("gui.gtcalcboard.error.access_denied");
            return;
        }
        if (hasPageLoadFailed(id) || (isTeamMode() && hasPageLoadFailed(getActiveTeamPageId()))) {
            BoardToast.show("gui.gtcalcboard.save_load_failed.retry");
            return;
        }
        UUID request;
        if (isTeamMode() && id.equals(getActiveTeamPageId())) {
            if (isPageLoading(id)) return;
            if (!isPageDirty(id)) markPageDirty(id);
            request = submitDraft(id, message);
            if (request == null) return;
        } else {
            byte[] bytes = encodeGraph(graph);
            if (bytes == null) return;
            if (page == null) page = new TeamWorkspacePage(id, title, 0, null);
            request = sendGraph(page, page.getPageRevision(), message, bytes, graph.getNodes().size());
        }
        saveNotices.put(request, new SaveNotice(key(id), successKey, title));
    }

    private static byte[] encodeGraph(FlowGraph graph) {
        try {
            return BlueprintCodec.compressTag(graph.serializeNBT());
        } catch (RuntimeException e) {
            LOGGER.warn("Could not encode team graph", e);
            BoardToast.show("gui.gtcalcboard.error.generic");
            return null;
        }
    }

    private PageKey key(String pageId) {
        return new PageKey(currentTeamId, pageId);
    }

    public void markPageDirty(String pageId) {
        if (pageId == null) return;
        Draft draft = drafts.get(key(pageId));
        if (draft == null) {
            FlowGraph graph = getTeamGraph(pageId);
            if (hasPageLoadFailed(pageId)) return;
            TeamWorkspacePage page = getRemotePage(pageId);
            int base = cachedRevisions.getOrDefault(pageId, page == null ? 1 : page.getPageRevision());
            drafts.put(key(pageId), new Draft(graph, base));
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

    private UUID sendGraph(TeamWorkspacePage page, int revision, String message, byte[] data, int nodes) {
        return ClientChunkedStreamHelper.commitPageSafely(sendChunk, currentTeamId, page.getPageId(), page.getTitle(),
                page.getFolderPath(), page.getPageType().name(), page.getParentPageId(), page.getParentModuleNodeId(),
                Settings.of(page), revision, message, data, nodes, 0, 0);
    }

    private UUID submitDraft(String pageId, String message) {
        Draft draft = drafts.get(key(pageId));
        TeamWorkspacePage page = getRemotePage(pageId);
        if (draft == null || page == null || currentTeamId == null) return null;
        if (draft.pending != null || pendingSettings.containsKey(pageId)) {
            draft.saveAgain = true;
            return null;
        }
        byte[] data = encodeGraph(draft.graph);
        if (data == null) return null;
        UUID id = sendGraph(page, draft.base, message, data, draft.graph.getNodes().size());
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
        if (!draft.editedSinceSend && matchesSubmission(draft.graph, sent)) {
            drafts.remove(key(id));
            if (page != null && page.getPageRevision() == revision) {
                for (var removal : draft.moduleRemovals) {
                    if (draft.graph.getNodes().stream().anyMatch(n -> removal.containsKey(n.getSubPageId()))) continue;
                    if (removal.entrySet().stream().allMatch(e -> canRemoveModule(e.getKey(), e.getValue()))) {
                        removal.keySet().forEach(this::removeTeamPage);
                    }
                }
            }
            if (page != null && page.getPageRevision() > revision) requestPageDataIfNeeded(id);
        } else if (draft.saveAgain) {
            submitDraft(id, "Auto-saved changes");
        }
        return true;
    }

    private static boolean matchesSubmission(FlowGraph graph, Submission sent) {
        try {
            return graph.serializeNBT().equals(BlueprintCodec.decompressTag(sent.bytes()));
        } catch (RuntimeException e) {
            LOGGER.warn("Could not verify team draft against submission", e);
            return false;
        }
    }

    public @Nonnull UUID resolvePacketTeamId() {
        UUID teamId = getCurrentTeamId();
        if (teamId != null) return teamId;
        var mc = ClientSafetyHelper.getMinecraftIfAvailable();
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
        if (Objects.equals(this.currentTeamId, currentTeamId)) return;
        // A reply for the old team may never arrive. Keep its draft retryable on return.
        for (Draft draft : drafts.values()) {
            draft.pending = null;
            draft.saveAgain = false;
        }
        clearTeamState();
        this.currentTeamId = currentTeamId;
        if (currentTeamId == null) currentMode = WorkspaceMode.LOCAL;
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

    public boolean isSourcePending(String id) {
        return isTeamMode() && id != null && remotePages.containsKey(id) && !isPageDirty(id) && !isPageLoaded(id);
    }

    public WorkspaceFlowCoordinator.WorkspaceFlowResult coordinateTeamFlow() {
        List<BoardPage> pages = getTeamPagesAsBoardPages();
        // Keep stale graphs available for recovery, but never allocate from them.
        pages.replaceAll(page -> isSourcePending(page.getId()) && !page.getGraph().getNodes().isEmpty()
                ? new BoardPage(page.getId(), page.getName(), new FlowGraph()) : page);
        return WorkspaceFlowCoordinator.coordinate(pages, id -> {
            if (!isSourcePending(id)) return false;
            if (failedRevisions.getOrDefault(id, -1) < remotePages.get(id).getPageRevision()) requestPageDataIfNeeded(id);
            return true;
        });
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
        String parentId = tp.getParentPageId();
        // A nested module moves up a level when its former parent is expanded.
        if (tp.isModuleSubPage() && !remotePages.containsKey(parentId)) {
            for (String id : remotePages.keySet()) {
                FlowGraph candidate = cachedGraph(id);
                if (candidate == null) continue;
                var module = candidate.findNodeById(tp.getParentModuleNodeId());
                if (module != null && tp.getPageId().equals(module.getSubPageId())) {
                    parentId = id;
                    break;
                }
            }
        }
        bp.setParentPageId(parentId);
        bp.setParentModuleNodeId(tp.getParentModuleNodeId());
        if (tp.getDefaultVoltageTierOrdinal() >= 0 && tp.getDefaultVoltageTierOrdinal() < GTVoltageTier.values().length) {
            bp.setDefaultVoltageTier(GTVoltageTier.values()[tp.getDefaultVoltageTierOrdinal()]);
        } else {
            bp.setDefaultVoltageTier(null);
        }
        bp.setAutoEquipEnergyHatches(tp.isAutoEquipEnergyHatches());
        String folder = tp.getFolderPath();
        String title = tp.getTitle();
        if (folder.isEmpty() && title != null && title.contains("/")) {
            int lastSlash = title.lastIndexOf('/');
            folder = title.substring(0, lastSlash).trim();
            String simpleName = title.substring(lastSlash + 1).trim();
            bp.setName(simpleName);
            bp.setFolderPath(folder);
        } else {
            bp.setName(title);
            bp.setFolderPath(folder);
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
        boolean refresh = revision > page.getPageRevision() && loadingPages.remove(id);
        page.setPageRevision(Math.max(revision, page.getPageRevision()));
        // A consecutive settings revision carries the same graph.
        cachedRevisions.replace(id, revision - 1, revision);
        if (refresh) requestPageDataIfNeeded(id);
        Draft draft = drafts.get(key(id));
        if (draft != null && draft.base == revision - 1) draft.base = revision;

        Settings confirmed = new Settings((byte) packet.getDefaultVoltageTierOrdinal(), packet.isAutoEquipEnergyHatches());
        if (ours) finishSettings(id, confirmed);
        else applyRemoteSettings(page, confirmed);
    }

    private void applyRemoteSettings(TeamWorkspacePage page, Settings confirmed) {
        String id = page.getPageId();
        PendingSettings pending = pendingSettings.get(id);
        if (pending != null) {
            pendingSettings.put(id, new PendingSettings(pending.id(), confirmed, pending.submitted()));
            return;
        }
        page.applySettings(confirmed.tier(), confirmed.hatches());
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
        FlowGraph graph = cachedGraph(pageId);
        if (graph != null) return graph;
        TeamWorkspacePage page = remotePages.get(pageId);
        if (page != null && page.getCompressedGraphData().length > 0 && !hasPageLoadFailed(pageId)) {
            graph = decodePage(pageId, page.getPageRevision(), page.getCompressedGraphData());
            if (graph != null) {
                teamGraphs.put(pageId, graph);
                cachedRevisions.put(pageId, page.getPageRevision());
                return graph;
            }
        }
        return teamGraphs.computeIfAbsent(pageId, ignored -> new FlowGraph());
    }

    private final Map<String, Integer> failedRevisions = new HashMap<>();

    public boolean hasPageLoadFailed(String id) {
        return failedRevisions.containsKey(id);
    }

    private FlowGraph decodePage(String id, int revision, byte[] bytes) {
        try {
            if (bytes != null && bytes.length == 0) return new FlowGraph();
            CompoundTag tag = BlueprintCodec.decompressTag(bytes);
            if (!tag.contains("nodes") || !tag.contains("connections")) {
                throw new IllegalArgumentException("Missing team graph lists");
            }
            return FlowGraph.deserializeNBT(tag);
        } catch (RuntimeException e) {
            LOGGER.warn("Could not load team page {} revision {}", id, revision, e);
            failedRevisions.put(id, revision);
            BoardToast.show("gui.gtcalcboard.error.team_page_load", id);
            return null;
        }
    }

    private final Set<String> loadingPages = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Map<String, Integer> cachedRevisions = new ConcurrentHashMap<>();

    public boolean isPageLoading(String pageId) {
        return pageId != null && loadingPages.contains(pageId);
    }

    public boolean isPageLoaded(String pageId) {
        if (pageId == null || hasPageLoadFailed(pageId)) return false;
        TeamWorkspacePage page = remotePages.get(pageId);
        if (page == null) return false;
        Integer cachedRev = cachedRevisions.get(pageId);
        return teamGraphs.containsKey(pageId) && cachedRev != null && cachedRev == page.getPageRevision();
    }

    public void requestPageDataIfNeeded(String pageId) {
        if (pageId == null || isPageDirty(pageId) || !isCollaborationEnabled() || isPageLoaded(pageId)) return;
        int cachedRev = hasPageLoadFailed(pageId) ? 0 : cachedRevisions.getOrDefault(pageId, 0);
        if (!loadingPages.add(pageId)) return;
        com.gtceu.calcboard.network.NetworkHandler.sendToServer(
                new com.gtceu.calcboard.network.packet.c2s.C2SRequestPageDataPacket(pageId, cachedRev)
        );
    }

    public void applyPageData(String pageId, int revision, byte[] compressedNBT) {
        if (pageId == null) return;
        TeamWorkspacePage page = remotePages.get(pageId);
        if (page != null && revision < page.getPageRevision()) return;
        if (revision < failedRevisions.getOrDefault(pageId, 0)) return;
        loadingPages.remove(pageId);
        if (isPageDirty(pageId)) return;
        // The graph retained on save acknowledgment owns the local undo and redo stacks.
        if (page != null && revision == page.getPageRevision() && isPageLoaded(pageId)
                && Arrays.equals(page.getCompressedGraphData(), compressedNBT)) return;
        FlowGraph graph = decodePage(pageId, revision, compressedNBT);
        if (graph == null) return;
        failedRevisions.remove(pageId);
        if (page != null) {
            page.setPageRevision(revision);
            page.setCompressedGraphData(compressedNBT);
        }
        teamGraphs.put(pageId, graph);
        cachedRevisions.put(pageId, revision);

        net.minecraft.client.Minecraft mc = ClientSafetyHelper.getMinecraftIfAvailable();
        if (mc != null && mc.screen instanceof BoardScreen bs) {
            if (pageId.equals(activeTeamPageId)) {
                bs.rebuildWidgets();
            } else if (bs.getMultiblockBOMDialog() != null && bs.getMultiblockBOMDialog().isVisible()) {
                bs.getMultiblockBOMDialog().markDirty();
            }
            if (isTeamMode()) bs.markSummaryDirty();
        }
    }

    public void updateWorkspaceMeta(com.gtceu.calcboard.network.packet.s2c.S2CSyncWorkspaceMetaPacket packet) {
        serverSupported = true;
        UUID teamId = packet.getTeamId();
        if (teamId == null || (teamId.getMostSignificantBits() == 0L && teamId.getLeastSignificantBits() == 0L)) {
            setCurrentTeamId(null);
            setCurrentTeamName("Team Workspace");
            serverPageIds = Set.of();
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
                        // Keep the old graph for recovery, tagged with its old revision.
                        loadingPages.remove(pm.getPageId());
                        page.setCompressedGraphData(null);
                    }
                    page.setPageRevision(Math.max(page.getPageRevision(), pm.getRevision()));
                }
                if (pm.getSettings() != null && pm.getRevision() == page.getPageRevision()) {
                    applyRemoteSettings(page, pm.getSettings());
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

            serverPageIds = newPageIds;
            // Remove deleted pages
            remotePages.keySet().removeIf(pid -> !newPageIds.contains(pid) && !isPageDirty(pid));
            teamGraphs.keySet().removeIf(pid -> !newPageIds.contains(pid));
            loadingPages.retainAll(newPageIds);
            cachedRevisions.keySet().retainAll(newPageIds);
            failedRevisions.keySet().retainAll(newPageIds);

            selectVisiblePageIfMissing();

            // Auto fetch active page data if not cached
            requestPageDataIfNeeded(activeTeamPageId);
        }
    }

    private void selectVisiblePageIfMissing() {
        if (!remotePages.containsKey(activeTeamPageId)) {
            activeTeamPageId = remotePages.values().stream().filter(page -> !page.isModuleSubPage())
                    .map(page -> page.getPageId()).findFirst().orElse("page_main");
        }
    }

    public void updateRemotePages(List<TeamWorkspacePage> pages) {
        Map<String, TeamWorkspacePage> previous = new HashMap<>(remotePages);
        serverPageIds = Set.of();
        remotePages.clear();
        if (pages != null && !pages.isEmpty()) {
            for (TeamWorkspacePage p : pages) {
                String id = p.getPageId();
                TeamWorkspacePage prior = previous.get(id);
                if (prior != null && (isPageDirty(id) || p.getPageRevision() < prior.getPageRevision()
                        || p.getPageRevision() < failedRevisions.getOrDefault(id, 0))) {
                    remotePages.put(id, prior);
                    continue;
                }
                loadingPages.remove(id);
                FlowGraph graph = decodePage(id, p.getPageRevision(), p.getCompressedGraphData());
                if (graph == null) {
                    if (prior == null) p.setCompressedGraphData(null);
                    remotePages.put(id, previous.getOrDefault(id, p));
                    continue;
                }
                failedRevisions.remove(id);
                remotePages.put(id, p);
                teamGraphs.put(id, graph);
                cachedRevisions.put(id, p.getPageRevision());
                if (p.isLocked() && isCurrentPlayer(p.getLockHolderUUID(), p.getLockHolderName())) {
                    myHeldLocks.put(id, true);
                }
            }
            serverPageIds = Set.copyOf(remotePages.keySet());
            loadingPages.retainAll(remotePages.keySet());
            teamGraphs.keySet().retainAll(remotePages.keySet());
            cachedRevisions.keySet().retainAll(remotePages.keySet());
            failedRevisions.keySet().retainAll(remotePages.keySet());
            selectVisiblePageIfMissing();
        } else {
            loadingPages.clear();
            teamGraphs.clear();
            cachedRevisions.clear();
            failedRevisions.clear();
            TeamWorkspacePage defaultPage = new TeamWorkspacePage("page_main", "Main Workspace");
            remotePages.put("page_main", defaultPage);
            teamGraphs.put("page_main", new FlowGraph());
            activeTeamPageId = "page_main";
        }
    }

    public TeamWorkspacePage getHistoryPage(String pageId) {
        return serverPageIds.contains(pageId) ? remotePages.get(pageId) : null;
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
            if (uuid.equals(m.getPlayerUUID()) && !m.getPlayerName().isEmpty()) {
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
            net.minecraft.client.Minecraft mc = ClientSafetyHelper.getMinecraftIfAvailable();
            var player = mc == null ? null : mc.player;
            if (player != null) {
                UUID myUUID = player.getUUID();
                if (myUUID.equals(lockHolderUUID)) {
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
        failedRevisions.remove(page.getPageId());
        remotePages.put(page.getPageId(), page);
        if (graph != null) {
            teamGraphs.put(page.getPageId(), graph);
            cachedRevisions.put(page.getPageId(), page.getPageRevision());
            drafts.put(key(page.getPageId()), new Draft(graph, 0));
        } else {
            markPageDirty(page.getPageId());
        }

        if (isCollaborationEnabled()) submitDraft(page.getPageId(), "Created " + page.getTitle());
    }

    public C2SDeleteTeamPagePacket captureDelete(String pageId) {
        TeamWorkspacePage page = getRemotePage(pageId);
        Draft draft = drafts.get(key(pageId));
        int revision = page == null ? -1 : page.getPageRevision();
        return new C2SDeleteTeamPagePacket(resolvePacketTeamId(), pageId, draft == null ? revision : draft.base);
    }

    public void removeTeamPage(String pageId) {
        if (pageId == null) return;
        var request = captureDelete(pageId);
        remotePages.remove(pageId);
        teamGraphs.remove(pageId);
        loadingPages.remove(pageId);
        cachedRevisions.remove(pageId);
        failedRevisions.remove(pageId);
        drafts.remove(key(pageId));
        pendingSettings.remove(pageId);
        myHeldLocks.remove(pageId);
        pageViewports.remove(pageId);

        if (isCollaborationEnabled()) NetworkHandler.sendToServer(request);
    }

    @Override
    public boolean readyForRemoval(String pageId) {
        if (isPageLoaded(pageId)) return true;
        requestPageDataIfNeeded(pageId);
        return false;
    }

    public void restoreTeamPage(BoardPage page) {
        if (page == null) return;
        TeamWorkspacePage tp = new TeamWorkspacePage(page.getId(), page.getName(), page.getFolderPath(), 1, new byte[0]);
        tp.setPageType(page.getPageType());
        tp.setParentPageId(page.getParentPageId());
        tp.setParentModuleNodeId(page.getParentModuleNodeId());
        tp.applySettings((byte) (page.getDefaultVoltageTier() == null ? -1 : page.getDefaultVoltageTier().ordinal()),
                page.isAutoEquipEnergyHatches());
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
    public java.util.List<String> moduleChildren(String parentId) {
        return getRemotePages().stream()
                .filter(p -> p.isModuleSubPage() && parentId.equals(p.getParentPageId()))
                .map(p -> p.getPageId()).toList();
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
        addTeamPage(subTeamPage, subGraph);
        if (parentPageId != null && !parentPageId.isEmpty()) {
            markPageDirty(parentPageId);
        }
    }

    private boolean canRemoveModule(String id, ModuleRemoval expected) {
        return isPageLoaded(id) && cachedGraph(id) == expected.graph()
                && getRemotePage(id).getPageRevision() == expected.revision()
                && !isPageDirty(id) && !pendingSettings.containsKey(id);
    }

    @Override
    public void removeExpandedPage(FlowGraph parent, BoardPage child) {
        removeModulePages(parent, List.of(child));
    }

    @Override
    public void removeModulePages(FlowGraph parent, List<BoardPage> pages) {
        if (!isCollaborationEnabled()) {
            for (BoardPage page : pages) removeModuleSubPage(page.getId());
            return;
        }
        var owner = findPageForGraph(parent);
        if (owner == null || owner.getGraph() != parent) return;
        markPageDirty(owner.getId());
        Draft draft = drafts.get(key(owner.getId()));
        if (draft == null) return;
        // Keep the entire subtree if any of its pages cannot safely be removed.
        Map<String, ModuleRemoval> removal = new LinkedHashMap<>();
        for (BoardPage page : pages) {
            String id = page.getId();
            var remote = getRemotePage(id);
            if (remote == null) return;
            var expected = new ModuleRemoval(page.getGraph(), remote.getPageRevision());
            if (!canRemoveModule(id, expected)) return;
            removal.put(id, expected);
        }
        draft.moduleRemovals.add(removal);
    }

    @Override
    public void removeModuleSubPage(String subPageId) {
        if (subPageId == null || subPageId.isEmpty()) return;
        if (getRemotePage(subPageId) != null) removeTeamPage(subPageId);
    }

    @Override
    public void restoreModuleSubPage(BoardPage page) {
        if (page != null && getRemotePage(page.getId()) == null) restoreTeamPage(page);
    }

    public void clear() {
        currentMode = WorkspaceMode.LOCAL;
        currentTeamId = null;
        serverSupported = false;
        drafts.clear();
        clearTeamState();
        com.gtceu.calcboard.api.storage.WorkspacePageRegistry.registerCollaborativeHandler(this);
    }

    private void clearTeamState() {
        globalRevision = 1;
        WorkspaceFlowCoordinator.invalidate();
        currentTeamName = "Team Workspace";
        activeTeamPageId = "page_main";
        serverPageIds = Set.of();
        remotePages.clear();
        teamGraphs.clear();
        commitHistory.clear();
        activePresence.clear();
        myHeldLocks.clear();
        saveNotices.clear();
        loadingPages.clear();
        failedRevisions.clear();
        cachedRevisions.clear();
        pageViewports.clear();
        pendingSettings.clear();
        ChunkedPayloadAssembler.clear();
    }
}



