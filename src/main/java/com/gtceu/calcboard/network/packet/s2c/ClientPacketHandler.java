package com.gtceu.calcboard.network.packet.s2c;

import com.gtceu.calcboard.client.util.ClientSafetyHelper;
import com.gtceu.calcboard.client.gui.BoardScreen;
import com.gtceu.calcboard.client.gui.widget.BoardToast;
import com.gtceu.calcboard.client.team.ClientWorkspaceState;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import com.gtceu.calcboard.network.packet.c2s.UpdatePageSettingsPacket;

import java.util.UUID;

/**
 * Handles incoming S2C network packets on the physical client thread.
 */
public class ClientPacketHandler {

    private static boolean prepareTeamChange(ClientWorkspaceState state, UUID teamId) {
        if (state.getCurrentTeamId() == null || state.getCurrentTeamId().equals(teamId)) return false;
        Minecraft mc = ClientSafetyHelper.getMinecraftIfAvailable();
        if (mc != null && mc.screen instanceof BoardScreen board) {
            // Close callbacks must still target the previous workspace.
            board.getDialogManager().closeAllDialogs();
            if (state.isTeamMode()) {
                board.getCanvasHandler().getStateMachine().returnToIdle();
                board.getCanvasHandler().getWireHandler().cancelWireDrag();
                board.clearSelection();
            }
        }
        return true;
    }

    public static void handleSyncWorkspace(S2CSyncWorkspacePacket packet) {
        ClientWorkspaceState state = ClientWorkspaceState.getInstance();
        boolean changed = prepareTeamChange(state, packet.getTeamId());
        state.setServerSupported(true);
        UUID teamId = packet.getTeamId();
        if (teamId == null || (teamId.getMostSignificantBits() == 0L && teamId.getLeastSignificantBits() == 0L)) {
            state.setCurrentTeamId(null);
            state.setCurrentTeamName("Team Workspace");
            state.updateRemotePages(java.util.Collections.emptyList());
            state.updateCommitHistory(java.util.Collections.emptyList());
        } else {
            state.setCurrentTeamId(teamId);
            state.setCurrentTeamName(packet.getTeamName());
            state.setGlobalRevision(packet.getGlobalRevision());
            state.updateRemotePages(packet.getPages());
            state.updateCommitHistory(packet.getCommits());
        }

        Minecraft mc = ClientSafetyHelper.getMinecraftIfAvailable();
        if (mc != null && mc.screen instanceof BoardScreen bs) {
            if (changed && state.isTeamMode()) bs.restoreTeamViewport(state, state.getActiveTeamPageId());
            bs.rebuildWidgets();
            bs.markSummaryDirty();
        }
    }

    public static void handleLockResult(S2CLockResultPacket packet) {
        ClientWorkspaceState state = ClientWorkspaceState.getInstance();
        if (!packet.getTeamId().equals(state.getCurrentTeamId())) return;
        Minecraft mc = ClientSafetyHelper.getMinecraftIfAvailable();
        UUID myUUID = mc != null && mc.player != null ? mc.player.getUUID() : null;

        boolean isMe = myUUID != null && myUUID.equals(packet.getLockHolderUUID());
        state.setLockHeld(packet.getPageId(), isMe);

        var page = state.getRemotePage(packet.getPageId());
        if (page != null) {
            if (packet.isSuccess() || packet.getLockHolderUUID() != null) {
                page.setLockHolderUUID(packet.getLockHolderUUID());
                page.setLockHolderName(packet.getLockHolderName());
                page.setLockExpiresTimestamp(packet.getExpiresTimestamp());
            } else {
                page.setLockHolderUUID(null);
                page.setLockHolderName("");
                page.setLockExpiresTimestamp(0L);
            }
        }

        if (mc != null && mc.screen instanceof BoardScreen bs) {
            bs.rebuildWidgets();
            bs.markSummaryDirty();
        }

        if (!packet.isSuccess() && packet.getLockHolderName() != null && !packet.getLockHolderName().isEmpty()) {
            BoardToast.show("gui.gtcalcboard.toast.lock_busy", packet.getLockHolderName());
        }
    }

    public static void handlePresence(S2CBroadcastPresencePacket packet) {
        ClientWorkspaceState state = ClientWorkspaceState.getInstance();
        if (!packet.getTeamId().equals(state.getCurrentTeamId())) return;
        state.updatePresence(packet.getActiveMembers());

        Minecraft mc = ClientSafetyHelper.getMinecraftIfAvailable();
        if (mc != null && mc.screen instanceof BoardScreen bs) {
            bs.markSummaryDirty();
        }
    }

    public static void handleError(S2CWorkspaceErrorPacket packet) {
        BoardToast.show("gui.gtcalcboard.toast.error", Component.translatable(packet.getMessageKey()).getString());
    }

    public static void handleWriteResult(S2CWorkspaceWriteResult result) {
        ClientWorkspaceState state = ClientWorkspaceState.getInstance();
        if (!result.teamId().equals(state.getCurrentTeamId())) return;
        boolean graph = state.finishCommit(result);
        if (result.errorKey().isEmpty()) return;
        if (result.requestId().equals(state.pendingSettingsId(result.pageId()))) {
            state.rejectSettings(result);
            refreshScreenIfActive(result.pageId());
        }
        if (graph) {
            var page = state.getRemotePage(result.pageId());
            BoardToast.show("gui.gtcalcboard.toast.draft_retained", page == null ? result.pageId() : page.getTitle());
        } else {
            BoardToast.show("gui.gtcalcboard.toast.error", Component.translatable(result.errorKey()).getString());
        }
    }

    public static void handleUpdatePageSettings(UpdatePageSettingsPacket packet) {
        ClientWorkspaceState state = ClientWorkspaceState.getInstance();
        state.confirmSettings(packet);
        refreshScreenIfActive(packet.getPageId());
    }

    private static void refreshScreenIfActive(String pageId) {
        Minecraft mc = ClientSafetyHelper.getMinecraftIfAvailable();
        if (mc != null && mc.screen instanceof BoardScreen bs) {
            bs.refreshPageSettings(pageId);
        }
    }

    public static void handleSyncWorkspaceMeta(S2CSyncWorkspaceMetaPacket packet) {
        ClientWorkspaceState state = ClientWorkspaceState.getInstance();
        boolean changed = prepareTeamChange(state, packet.getTeamId());
        state.updateWorkspaceMeta(packet);

        Minecraft mc = ClientSafetyHelper.getMinecraftIfAvailable();
        if (mc != null && mc.screen instanceof BoardScreen bs) {
            if (changed && state.isTeamMode()) bs.restoreTeamViewport(state, state.getActiveTeamPageId());
            bs.rebuildWidgets();
            bs.markSummaryDirty();
        }
    }

    public static void handleSyncPageData(S2CSyncPageDataPacket packet) {
        ClientWorkspaceState state = ClientWorkspaceState.getInstance();
        if (!packet.getTeamId().equals(state.getCurrentTeamId())) return;
        state.applyPageData(packet.getPageId(), packet.getRevision(), packet.getCompressedNBT());
    }

    public static void handleChunkedData(S2CChunkedDataPacket packet) {
        ClientWorkspaceState state = ClientWorkspaceState.getInstance();
        if (!packet.getTeamId().equals(state.getCurrentTeamId())) return;
        byte[] complete = com.gtceu.calcboard.client.team.ChunkedPayloadAssembler.appendChunk(
                packet.getTransferId(),
                packet.getChunkIndex(),
                packet.getTotalChunks(),
                packet.getChunkBytes()
        );
        if (complete != null) {
            state.applyPageData(packet.getPageId(), packet.getRevision(), complete);
        }
    }

    public static void handleSyncCommitHistory(S2CSyncCommitHistoryPacket packet) {
        ClientWorkspaceState state = ClientWorkspaceState.getInstance();
        if (!packet.getTeamId().equals(state.getCurrentTeamId())) return;
        state.updateCommitHistory(packet.getCommits());

        Minecraft mc = ClientSafetyHelper.getMinecraftIfAvailable();
        if (mc != null && mc.screen instanceof BoardScreen bs) {
            bs.markSummaryDirty();
        }
    }

    public static void handleOpenBoard(S2COpenBoardPacket packet) {
        com.gtceu.calcboard.client.storage.ClientPreferenceManager.getInstance().markWelcomeMessageSeen();
        Minecraft mc = Minecraft.getInstance();
        mc.tell(() -> BoardScreen.openScreen(mc.screen));
    }

    public static void handleAe2CraftingEta(S2CAe2CraftingEtaPacket packet) {
        com.gtceu.calcboard.client.gui.compat.ae2.ClientCraftingEtaHolder.getInstance().setCurrentResult(packet.getResult());
    }
}

