package com.gtceu.calcboard.network.packet.c2s;

import com.gtceu.calcboard.api.team.TeamWorkspacePage.Settings;
import com.gtceu.calcboard.api.storage.PageType;
import com.gtceu.calcboard.network.NetworkHandler;
import com.gtceu.calcboard.network.packet.s2c.S2CLockResultPacket;
import com.gtceu.calcboard.network.packet.s2c.S2CWorkspaceWriteResult;
import com.gtceu.calcboard.api.team.CommitLogEntry;
import com.gtceu.calcboard.api.team.TeamWorkspacePage;
import com.gtceu.calcboard.server.storage.*;
import com.gtceu.calcboard.server.team.TeamProviderRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

import javax.annotation.Nonnull;

import static java.util.Objects.requireNonNull;

public class C2SCommitWorkspacePacket {

    private final UUID requestId;
    private final @Nonnull UUID teamId;
    private final String pageId;
    private final String pageTitle;
    private final String folderPath;
    private final int revision;
    private final String commitMessage;
    private final byte[] compressedNBT;
    private final int addedNodes;
    private final int modifiedNodes;
    private final int deletedNodes;
    private final String pageType;
    private final String parentPageId;
    private final String parentModuleNodeId;
    private final Settings settings;

    public C2SCommitWorkspacePacket(UUID teamId, String pageId, String pageTitle, String folderPath, int revision, String commitMessage, byte[] compressedNBT, int addedNodes, int modifiedNodes, int deletedNodes, String pageType, String parentPageId, String parentModuleNodeId) {
        this(UUID.randomUUID(), teamId, pageId, pageTitle, folderPath, revision, commitMessage, compressedNBT, addedNodes, modifiedNodes, deletedNodes, pageType, parentPageId, parentModuleNodeId, Settings.DEFAULT);
    }

    public C2SCommitWorkspacePacket(UUID requestId, UUID teamId, String pageId, String pageTitle, String folderPath, int revision, String commitMessage, byte[] compressedNBT, int addedNodes, int modifiedNodes, int deletedNodes, String pageType, String parentPageId, String parentModuleNodeId, Settings settings) {
        this.requestId = requestId;
        this.teamId = teamId != null ? teamId : new UUID(0L, 0L);
        this.pageId = pageId != null ? pageId : "default";
        this.pageTitle = pageTitle != null ? pageTitle : "Page";
        this.folderPath = folderPath != null ? folderPath : "";
        this.revision = revision;
        this.commitMessage = commitMessage != null ? commitMessage : "";
        this.compressedNBT = compressedNBT != null ? compressedNBT : new byte[0];
        this.addedNodes = addedNodes;
        this.modifiedNodes = modifiedNodes;
        this.deletedNodes = deletedNodes;
        this.pageType = pageType != null ? pageType : "STANDARD";
        this.parentPageId = parentPageId != null ? parentPageId : "";
        this.parentModuleNodeId = parentModuleNodeId != null ? parentModuleNodeId : "";
        this.settings = settings;
    }

    public C2SCommitWorkspacePacket(UUID teamId, String pageId, String pageTitle, String folderPath, int revision, String commitMessage, byte[] compressedNBT, int addedNodes, int modifiedNodes, int deletedNodes) {
        this(teamId, pageId, pageTitle, folderPath, revision, commitMessage, compressedNBT, addedNodes, modifiedNodes, deletedNodes, "STANDARD", "", "");
    }

    public C2SCommitWorkspacePacket(UUID teamId, String pageId, String pageTitle, int revision, String commitMessage, byte[] compressedNBT, int addedNodes, int modifiedNodes, int deletedNodes) {
        this(teamId, pageId, pageTitle, "", revision, commitMessage, compressedNBT, addedNodes, modifiedNodes, deletedNodes, "STANDARD", "", "");
    }

    public C2SCommitWorkspacePacket(FriendlyByteBuf buf) {
        this.requestId = buf.readUUID();
        this.teamId = buf.readUUID();
        this.pageId = buf.readUtf(256);
        this.pageTitle = buf.readUtf(256);
        this.revision = buf.readVarInt();
        this.commitMessage = buf.readUtf(1024);
        this.compressedNBT = buf.readByteArray();
        this.addedNodes = buf.readVarInt();
        this.modifiedNodes = buf.readVarInt();
        this.deletedNodes = buf.readVarInt();
        this.folderPath = buf.isReadable() ? buf.readUtf(256) : "";
        this.pageType = buf.isReadable() ? buf.readUtf(64) : "STANDARD";
        this.parentPageId = buf.isReadable() ? buf.readUtf(256) : "";
        this.parentModuleNodeId = buf.isReadable() ? buf.readUtf(256) : "";
        this.settings = revision == 0 ? Settings.read(buf) : Settings.DEFAULT;
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUUID(requireNonNull(requestId));
        buf.writeUUID(teamId);
        buf.writeUtf(pageId != null ? pageId : "default");
        buf.writeUtf(pageTitle != null ? pageTitle : "Page");
        buf.writeVarInt(revision);
        buf.writeUtf(commitMessage != null ? commitMessage : "");
        buf.writeByteArray(compressedNBT != null ? compressedNBT : new byte[0]);
        buf.writeVarInt(addedNodes);
        buf.writeVarInt(modifiedNodes);
        buf.writeVarInt(deletedNodes);
        buf.writeUtf(folderPath != null ? folderPath : "");
        buf.writeUtf(pageType != null ? pageType : "STANDARD");
        buf.writeUtf(parentPageId != null ? parentPageId : "");
        buf.writeUtf(parentModuleNodeId != null ? parentModuleNodeId : "");
        if (revision == 0) settings.write(buf);
    }

    public UUID getRequestId() {
        return requestId;
    }

    public void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;

            UUID playerTeamId = TeamProviderRegistry.getInstance().getPlayerTeamId(player);
            if (playerTeamId == null || !teamId.equals(playerTeamId) || !TeamProviderRegistry.getInstance().canPlayerEdit(player, playerTeamId)) {
                NetworkHandler.sendToPlayer(player, new S2CWorkspaceWriteResult(teamId, pageId, requestId, 0, "gui.gtcalcboard.error.access_denied"));
                return;
            }

            // 1. Lock ownership verification (RFC-003)
            WorkspaceLockManager lockMgr = WorkspaceLockManager.getInstance();
            if (!lockMgr.canCommit(playerTeamId, pageId, player.getUUID())) {
                NetworkHandler.sendToPlayer(player, new S2CWorkspaceWriteResult(teamId, pageId, requestId, 0, "gui.gtcalcboard.error.locked_by_other"));
                return;
            }

            commitAuthorized(player);
        });
        ctx.setPacketHandled(true);
    }

    void commitAuthorized(ServerPlayer player) {
        TeamBoardSavedData savedData = TeamBoardSavedData.get(player.serverLevel());
        if (savedData == null) {
            NetworkHandler.sendToPlayer(player, new S2CWorkspaceWriteResult(teamId, pageId, requestId, 0, "gui.gtcalcboard.error.generic"));
            return;
        }

        String teamName = TeamProviderRegistry.getInstance().getTeamDisplayName(teamId);
        TeamWorkspaceData ws = savedData.getOrCreateWorkspace(teamId, teamName);

        S2CWorkspaceWriteResult result = applyGraph(ws);
        if (!result.errorKey().isEmpty()) {
            NetworkHandler.sendToPlayer(player, result);
            NetworkHandler.sendToPlayer(player, ws.buildMetaPacket());
            return;
        }
        TeamWorkspacePage page = ws.getPage(pageId);

        // 4. Record commit history
        CommitLogEntry commit = new CommitLogEntry(
                ws.getGlobalRevision(),
                player.getUUID(),
                player.getGameProfile().getName(),
                System.currentTimeMillis(),
                pageId,
                commitMessage,
                addedNodes,
                modifiedNodes,
                deletedNodes
        );
        ws.addCommit(commit);

        // 5. Release lock after committing
        WorkspaceLockManager.getInstance().releaseLock(teamId, pageId, player.getUUID());

        // 6. Save world data
        savedData.setDirty();
        NetworkHandler.sendToPlayer(player, result);

        // 7. Broadcast lightweight meta packet and released lock to all team members
        NetworkHandler.broadcastToTeam(player.serverLevel(), teamId, ws.buildMetaPacket(), null);
        NetworkHandler.broadcastToTeam(player.serverLevel(), teamId, new S2CLockResultPacket(teamId, pageId, false, null, "", 0L), null);

        // 8. Targeted Streaming (RFC-003): Stream the committed page data only to active team members viewing this page
        java.util.Set<UUID> activePageHolders = TeamPresenceTracker.getInstance().getActiveViewersForPage(teamId, pageId);
        for (ServerPlayer member : player.serverLevel().getServer().getPlayerList().getPlayers()) {
            if (teamId.equals(TeamProviderRegistry.getInstance().getPlayerTeamId(member))) {
                if (activePageHolders.contains(member.getUUID())) {
                    ChunkedStreamHelper.sendPageDataSafely(member, teamId, pageId, result.revision(), page.getCompressedGraphData());
                }
            }
        }
    }

    S2CWorkspaceWriteResult applyGraph(TeamWorkspaceData workspace) {
        TeamWorkspacePage page = workspace.getPage(pageId);
        // Zero is create-only, including intentional module restores.
        if (page == null ? revision != 0 : revision <= 0 || page.getPageRevision() != revision) {
            return new S2CWorkspaceWriteResult(teamId, pageId, requestId, 0, "gui.gtcalcboard.error.revision_conflict");
        }
        page = workspace.commitPageGraph(pageId, pageTitle, folderPath, PageType.fromNameSafe(pageType, PageType.STANDARD),
                parentPageId, parentModuleNodeId, compressedNBT);
        if (revision == 0) page.applySettings(settings.tier(), settings.hatches());
        return new S2CWorkspaceWriteResult(teamId, pageId, requestId, page.getPageRevision(), "");
    }
}
