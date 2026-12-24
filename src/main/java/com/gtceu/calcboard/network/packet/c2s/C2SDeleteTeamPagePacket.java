package com.gtceu.calcboard.network.packet.c2s;

import com.gtceu.calcboard.network.NetworkHandler;
import com.gtceu.calcboard.network.packet.s2c.S2CLockResultPacket;
import com.gtceu.calcboard.network.packet.s2c.S2CWorkspaceErrorPacket;
import com.gtceu.calcboard.api.team.CommitLogEntry;
import com.gtceu.calcboard.api.team.TeamWorkspacePage;
import com.gtceu.calcboard.server.storage.TeamBoardSavedData;
import com.gtceu.calcboard.server.storage.TeamWorkspaceData;
import com.gtceu.calcboard.server.storage.WorkspaceLockManager;
import com.gtceu.calcboard.server.team.TeamProviderRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

import javax.annotation.Nonnull;

public class C2SDeleteTeamPagePacket {

    private final @Nonnull UUID teamId;
    private final String pageId;
    private final int expectedRevision;

    public C2SDeleteTeamPagePacket(UUID teamId, String pageId, int expectedRevision) {
        this.expectedRevision = expectedRevision;
        this.teamId = teamId != null ? teamId : new UUID(0L, 0L);
        this.pageId = pageId != null ? pageId : "default";
    }

    public C2SDeleteTeamPagePacket(FriendlyByteBuf buf) {
        this.teamId = buf.readUUID();
        this.pageId = buf.readUtf(256);
        this.expectedRevision = buf.readVarInt();
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUUID(teamId);
        buf.writeUtf(pageId != null ? pageId : "default");
        buf.writeVarInt(expectedRevision);
    }

    String delete(TeamWorkspaceData workspace, UUID player) {
        TeamWorkspacePage page = workspace.getPage(pageId);
        if (page == null || expectedRevision <= 0 || page.getPageRevision() != expectedRevision) {
            return "gui.gtcalcboard.error.revision_conflict";
        }
        WorkspaceLockManager locks = WorkspaceLockManager.getInstance();
        if (!locks.canCommit(teamId, pageId, player)) return "gui.gtcalcboard.error.locked_by_other";
        if (!page.isModuleSubPage() && workspace.getPages().stream().noneMatch(p -> p != page && !p.isModuleSubPage())) {
            return "gui.gtcalcboard.error.cannot_delete_last_page";
        }
        workspace.removePage(pageId);
        locks.releaseLock(teamId, pageId, player);
        return "";
    }

    public void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;

            UUID playerTeamId = TeamProviderRegistry.getInstance().getPlayerTeamId(player);
            if (!teamId.equals(playerTeamId)) {
                NetworkHandler.sendToPlayer(player, new S2CWorkspaceErrorPacket(403, "gui.gtcalcboard.error.access_denied"));
                return;
            }

            TeamBoardSavedData savedData = TeamBoardSavedData.get(player.serverLevel());
            if (savedData == null) return;

            String teamName = TeamProviderRegistry.getInstance().getTeamDisplayName(playerTeamId);
            TeamWorkspaceData ws = savedData.getOrCreateWorkspace(playerTeamId, teamName);

            TeamWorkspacePage targetPage = ws.getPage(pageId);
            boolean isSubPage = targetPage != null && targetPage.isModuleSubPage();

            if (!isSubPage && !TeamProviderRegistry.getInstance().canPlayerAdministerTeam(player, playerTeamId)) {
                NetworkHandler.sendToPlayer(player, new S2CWorkspaceErrorPacket(403, "gui.gtcalcboard.error.delete_no_permission"));
                return;
            }
            if (isSubPage && !TeamProviderRegistry.getInstance().canPlayerEdit(player, playerTeamId)) {
                NetworkHandler.sendToPlayer(player, new S2CWorkspaceErrorPacket(403, "gui.gtcalcboard.error.access_denied"));
                return;
            }

            String error = delete(ws, player.getUUID());
            if (!error.isEmpty()) {
                NetworkHandler.sendToPlayer(player, new S2CWorkspaceErrorPacket(409, error));
                NetworkHandler.sendToPlayer(player, ws.buildMetaPacket());
                return;
            }

            if (targetPage != null) {
                CommitLogEntry commit = new CommitLogEntry(
                        ws.getGlobalRevision(),
                        player.getUUID(),
                        player.getGameProfile().getName(),
                        System.currentTimeMillis(),
                        pageId,
                        "Deleted page: " + targetPage.getTitle(),
                        0, 0, 0
                );
                ws.addCommit(commit);

                savedData.setDirty();

                // Broadcast updated workspace meta and released lock to all teammates
                NetworkHandler.broadcastToTeam(player.serverLevel(), playerTeamId, ws.buildMetaPacket(), null);
                NetworkHandler.broadcastToTeam(player.serverLevel(), playerTeamId, new S2CLockResultPacket(teamId, pageId, false, null, "", 0L), null);
            }
        });
        ctx.setPacketHandled(true);
    }
}
