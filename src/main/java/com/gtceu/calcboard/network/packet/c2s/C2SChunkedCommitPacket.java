package com.gtceu.calcboard.network.packet.c2s;

import com.gtceu.calcboard.api.team.TeamWorkspacePage.Settings;
import com.gtceu.calcboard.network.NetworkHandler;
import com.gtceu.calcboard.network.packet.s2c.S2CWorkspaceWriteResult;
import com.gtceu.calcboard.server.storage.*;
import com.gtceu.calcboard.server.team.TeamProviderRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

import javax.annotation.Nonnull;

/**
 * C2S chunked commit packet allowing clients to stream large page NBT payloads in 512KB chunks.
 * Prevents Netty frame overflow (2MB limit) on large factory flow graphs.
 */
public class C2SChunkedCommitPacket {

    private final @Nonnull UUID transferId;
    private final @Nonnull UUID teamId;
    private final String pageId;
    private final String pageTitle;
    private final int revision;
    private final String commitMessage;
    private final int chunkIndex;
    private final int totalChunks;
    private final byte[] chunkData;
    private final int addedNodes;
    private final int modifiedNodes;
    private final int deletedNodes;
    private final String folderPath;
    private final String pageType;
    private final String parentPageId;
    private final String parentModuleNodeId;
    private final Settings settings;

    public C2SChunkedCommitPacket(UUID transferId, UUID teamId, String pageId, String pageTitle, String folderPath, int revision,
                                  String commitMessage, int chunkIndex, int totalChunks, byte[] chunkData,
                                  int addedNodes, int modifiedNodes, int deletedNodes,
                                  String pageType, String parentPageId, String parentModuleNodeId, Settings settings) {
        this.transferId = transferId != null ? transferId : UUID.randomUUID();
        this.teamId = teamId != null ? teamId : new UUID(0L, 0L);
        this.pageId = pageId != null ? pageId : "default";
        this.pageTitle = pageTitle != null ? pageTitle : "Page";
        this.folderPath = folderPath != null ? folderPath : "";
        this.revision = revision;
        this.commitMessage = commitMessage != null ? commitMessage : "";
        this.chunkIndex = chunkIndex;
        this.totalChunks = totalChunks;
        this.chunkData = chunkData != null ? chunkData : new byte[0];
        this.addedNodes = addedNodes;
        this.modifiedNodes = modifiedNodes;
        this.deletedNodes = deletedNodes;
        this.pageType = pageType != null ? pageType : "STANDARD";
        this.parentPageId = parentPageId != null ? parentPageId : "";
        this.parentModuleNodeId = parentModuleNodeId != null ? parentModuleNodeId : "";
        this.settings = settings;
    }

    public C2SChunkedCommitPacket(UUID transferId, UUID teamId, String pageId, String pageTitle, String folderPath, int revision,
                                  String commitMessage, int chunkIndex, int totalChunks, byte[] chunkData,
                                  int addedNodes, int modifiedNodes, int deletedNodes) {
        this(transferId, teamId, pageId, pageTitle, folderPath, revision, commitMessage, chunkIndex, totalChunks, chunkData, addedNodes, modifiedNodes, deletedNodes, "STANDARD", "", "", Settings.DEFAULT);
    }

    public C2SChunkedCommitPacket(UUID transferId, UUID teamId, String pageId, String pageTitle, int revision,
                                  String commitMessage, int chunkIndex, int totalChunks, byte[] chunkData,
                                  int addedNodes, int modifiedNodes, int deletedNodes) {
        this(transferId, teamId, pageId, pageTitle, "", revision, commitMessage, chunkIndex, totalChunks, chunkData, addedNodes, modifiedNodes, deletedNodes, "STANDARD", "", "", Settings.DEFAULT);
    }

    public C2SChunkedCommitPacket(FriendlyByteBuf buf) {
        this.transferId = buf.readUUID();
        this.teamId = buf.readUUID();
        this.pageId = buf.readUtf(256);
        this.pageTitle = buf.readUtf(256);
        this.revision = buf.readVarInt();
        this.commitMessage = buf.readUtf(1024);
        this.chunkIndex = buf.readVarInt();
        this.totalChunks = buf.readVarInt();
        this.chunkData = buf.readByteArray();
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
        buf.writeUUID(transferId);
        buf.writeUUID(teamId);
        buf.writeUtf(pageId != null ? pageId : "default");
        buf.writeUtf(pageTitle != null ? pageTitle : "Page");
        buf.writeVarInt(revision);
        buf.writeUtf(commitMessage != null ? commitMessage : "");
        buf.writeVarInt(chunkIndex);
        buf.writeVarInt(totalChunks);
        buf.writeByteArray(chunkData != null ? chunkData : new byte[0]);
        buf.writeVarInt(addedNodes);
        buf.writeVarInt(modifiedNodes);
        buf.writeVarInt(deletedNodes);
        buf.writeUtf(folderPath != null ? folderPath : "");
        buf.writeUtf(pageType != null ? pageType : "STANDARD");
        buf.writeUtf(parentPageId != null ? parentPageId : "");
        buf.writeUtf(parentModuleNodeId != null ? parentModuleNodeId : "");
        if (revision == 0) settings.write(buf);
    }

    public UUID getTransferId() {
        return transferId;
    }

    public UUID getTeamId() {
        return teamId;
    }

    public String getPageId() {
        return pageId;
    }

    public String getPageTitle() {
        return pageTitle;
    }

    public int getRevision() {
        return revision;
    }

    public String getCommitMessage() {
        return commitMessage;
    }

    public int getChunkIndex() {
        return chunkIndex;
    }

    public int getTotalChunks() {
        return totalChunks;
    }

    public byte[] getChunkData() {
        return chunkData;
    }

    public int getAddedNodes() {
        return addedNodes;
    }

    public int getModifiedNodes() {
        return modifiedNodes;
    }

    public int getDeletedNodes() {
        return deletedNodes;
    }

    public void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;

            var transfer = new ServerChunkedPayloadAssembler.Transfer(teamId, player.getUUID(), pageId, transferId);
            if (!ServerChunkedPayloadAssembler.validateChunkParameters(transfer, chunkIndex, totalChunks, chunkData)) {
                ServerChunkedPayloadAssembler.dropTransfer(transfer, "Invalid chunk parameters");
                NetworkHandler.sendToPlayer(player, new S2CWorkspaceWriteResult(teamId, pageId, transferId, 0, "gui.gtcalcboard.error.generic"));
                return;
            }

            UUID playerTeamId = TeamProviderRegistry.getInstance().getPlayerTeamId(player);
            if (playerTeamId == null || !teamId.equals(playerTeamId) || !TeamProviderRegistry.getInstance().canPlayerEdit(player, playerTeamId)) {
                ServerChunkedPayloadAssembler.dropTransfer(transfer, "Access denied");
                NetworkHandler.sendToPlayer(player, new S2CWorkspaceWriteResult(teamId, pageId, transferId, 0, "gui.gtcalcboard.error.access_denied"));
                return;
            }

            WorkspaceLockManager lockMgr = WorkspaceLockManager.getInstance();
            if (!lockMgr.canCommit(playerTeamId, pageId, player.getUUID())) {
                ServerChunkedPayloadAssembler.dropTransfer(transfer, "Locked by other");
                NetworkHandler.sendToPlayer(player, new S2CWorkspaceWriteResult(teamId, pageId, transferId, 0, "gui.gtcalcboard.error.locked_by_other"));
                return;
            }

            byte[] completeNBT = ServerChunkedPayloadAssembler.appendChunk(transfer, chunkIndex, totalChunks, chunkData);
            if (completeNBT == null) {
                if (!ServerChunkedPayloadAssembler.hasActiveTransfer(transfer)) {
                    NetworkHandler.sendToPlayer(player, new S2CWorkspaceWriteResult(teamId, pageId, transferId, 0, "gui.gtcalcboard.error.generic"));
                }
                return;
            }

            assembledCommit(completeNBT).commitAuthorized(player);
        });
        ctx.setPacketHandled(true);
    }

    C2SCommitWorkspacePacket assembledCommit(byte[] completeNBT) {
        return new C2SCommitWorkspacePacket(transferId, teamId, pageId, pageTitle, folderPath, revision,
                commitMessage, completeNBT, addedNodes, modifiedNodes, deletedNodes, pageType,
                parentPageId, parentModuleNodeId, settings);
    }
}
