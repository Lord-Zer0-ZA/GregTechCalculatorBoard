package com.gtceu.calcboard.network.packet.c2s;

import com.gtceu.calcboard.api.team.CommitLogEntry;
import com.gtceu.calcboard.api.team.TeamWorkspacePage;
import com.gtceu.calcboard.network.NetworkHandler;
import com.gtceu.calcboard.network.packet.s2c.S2CWorkspaceErrorPacket;
import com.gtceu.calcboard.server.storage.TeamBoardSavedData;
import com.gtceu.calcboard.server.storage.TeamWorkspaceData;
import com.gtceu.calcboard.server.storage.WorkspaceLockManager;
import com.gtceu.calcboard.server.team.TeamProviderRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import javax.annotation.Nonnull;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

public record C2SUpdateWorkspaceMetadataPacket(
        @Nonnull UUID teamId, @Nonnull Operation operation, @Nonnull String target, @Nonnull String value) {

    public enum Operation {
        RENAME_PAGE, MOVE_PAGE, MOVE_FOLDER, UNFILE_FOLDER
    }

    enum Result {
        UPDATED, UNCHANGED, INVALID, LOCKED
    }

    public C2SUpdateWorkspaceMetadataPacket(FriendlyByteBuf buf) {
        this(buf.readUUID(), buf.readEnum(Operation.class), buf.readUtf(256), buf.readUtf(256));
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUUID(teamId);
        buf.writeEnum(operation);
        buf.writeUtf(target, 256);
        buf.writeUtf(value, 256);
    }

    public void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;

            TeamProviderRegistry teams = TeamProviderRegistry.getInstance();
            if (!teamId.equals(teams.getPlayerTeamId(player)) || !teams.canPlayerEdit(player, teamId)) {
                NetworkHandler.sendToPlayer(player, new S2CWorkspaceErrorPacket(403, "gui.gtcalcboard.error.access_denied", true));
                return;
            }

            TeamBoardSavedData savedData = TeamBoardSavedData.get(player.serverLevel());
            if (savedData == null) return;
            TeamWorkspaceData workspace = savedData.getWorkspace(teamId);
            if (workspace == null) {
                NetworkHandler.sendToPlayer(player, new S2CWorkspaceErrorPacket(404, "gui.gtcalcboard.error.generic", true));
                return;
            }
            WorkspaceLockManager locks = WorkspaceLockManager.getInstance();
            Result result = apply(workspace, player.getUUID(), player.getGameProfile().getName(),
                    pageId -> locks.canCommit(teamId, pageId, player.getUUID()));
            switch (result) {
                case UPDATED -> {
                    savedData.setDirty();
                    NetworkHandler.broadcastToTeam(player.serverLevel(), teamId, workspace.buildMetaPacket(), null);
                }
                case LOCKED -> NetworkHandler.sendToPlayer(player, new S2CWorkspaceErrorPacket(423, "gui.gtcalcboard.error.locked_by_other", true));
                case INVALID -> NetworkHandler.sendToPlayer(player, new S2CWorkspaceErrorPacket(400, "gui.gtcalcboard.error.generic", true));
                case UNCHANGED -> { }
            }
        });
        ctx.setPacketHandled(true);
    }

    Result apply(TeamWorkspaceData workspace, UUID editorId, String editorName, Predicate<String> canEditPage) {
        String destination = value.trim();
        Map<TeamWorkspacePage, String> changes = new LinkedHashMap<>();
        if (operation == Operation.RENAME_PAGE || operation == Operation.MOVE_PAGE) {
            TeamWorkspacePage page = workspace.getPage(target);
            if (page == null || (operation == Operation.RENAME_PAGE && destination.isEmpty())) {
                return Result.INVALID;
            }
            String currentValue = operation == Operation.RENAME_PAGE ? page.getTitle() : page.getFolderPath();
            if (!destination.equals(currentValue)) {
                changes.put(page, destination);
            }
        } else {
            String source = target.trim();
            if (source.isEmpty()) return Result.INVALID;
            if (operation == Operation.MOVE_FOLDER) {
                if (destination.equals(source)) return Result.UNCHANGED;
                if (destination.isEmpty() || destination.startsWith(source + "/")) return Result.INVALID;
            }
            for (TeamWorkspacePage page : workspace.getPages()) {
                String path = page.getFolderPath();
                if (path.equals(source) || path.startsWith(source + "/")) {
                    String updated = operation == Operation.UNFILE_FOLDER ? "" : destination + path.substring(source.length());
                    changes.put(page, updated);
                }
            }
        }

        for (var change : changes.entrySet()) {
            if (change.getValue().length() > 256) return Result.INVALID;
            if (!canEditPage.test(change.getKey().getPageId())) return Result.LOCKED;
        }
        for (var change : changes.entrySet()) {
            TeamWorkspacePage page = change.getKey();
            String updated = change.getValue();
            String message;
            if (operation == Operation.RENAME_PAGE) {
                page.setTitle(updated);
                message = "Renamed page to " + updated;
            } else {
                page.setFolderPath(updated);
                message = updated.isEmpty() ? "Moved to root" : "Moved to " + updated;
            }
            // The graph revision remains valid for commits and cached graphs.
            workspace.addCommit(new CommitLogEntry(workspace.getGlobalRevision() + 1, editorId, editorName,
                    System.currentTimeMillis(), page.getPageId(), message, 0, 0, 0));
        }
        return changes.isEmpty() ? Result.UNCHANGED : Result.UPDATED;
    }
}
