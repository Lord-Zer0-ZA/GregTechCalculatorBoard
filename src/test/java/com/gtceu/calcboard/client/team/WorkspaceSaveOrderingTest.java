package com.gtceu.calcboard.client.team;

import com.gtceu.calcboard.api.history.BoardCommand;
import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.storage.BlueprintCodec;
import com.gtceu.calcboard.api.storage.BoardManager;
import com.gtceu.calcboard.api.team.CommitLogEntry;
import com.gtceu.calcboard.api.team.TeamWorkspacePage;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import com.gtceu.calcboard.client.gui.BoardScreen;
import com.gtceu.calcboard.client.gui.dialog.RecentSavesDialog;
import com.gtceu.calcboard.network.packet.c2s.UpdatePageSettingsPacket;
import com.gtceu.calcboard.network.packet.s2c.ClientPacketHandler;
import com.gtceu.calcboard.network.packet.s2c.S2CSyncWorkspaceMetaPacket;
import com.gtceu.calcboard.network.packet.s2c.S2CWorkspaceWriteResult;
import com.gtceu.calcboard.server.storage.TeamWorkspaceData;
import com.gtceu.calcboard.testutil.MinecraftBootstrapExtension;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assertions.*;

class WorkspaceSaveOrderingTest {
    private final ClientWorkspaceState client = ClientWorkspaceState.getInstance();
    private final TeamWorkspaceData server = new TeamWorkspaceData(UUID.randomUUID(), "Team");

    private final int previousRevision = client.getGlobalRevision();

    @BeforeEach
    void loadPages() {
        client.clear();
        client.setCurrentMode(ClientWorkspaceState.WorkspaceMode.TEAM);
        byte[] empty = BlueprintCodec.compressTag(new FlowGraph().serializeNBT());
        for (String id : List.of("page_main", "B")) {
            server.addOrUpdatePage(new TeamWorkspacePage(id, id, 1, empty));
        }
        client.updateWorkspaceMeta(server.buildMetaPacket());
        client.applyPageData("page_main", 1, empty);
        client.applyPageData("B", 1, empty);
    }

    @AfterEach
    void resetClient() {
        client.clear();
        client.setGlobalRevision(previousRevision);
    }

    private RecipeNode edit(String page) {
        RecipeNode node = RecipeNode.create(page, 20, 10, GTVoltageTier.LV);
        client.getTeamGraph(page).addNode(node);
        client.markPageDirty(page);
        return node;
    }

    @Test
    @ExtendWith(MinecraftBootstrapExtension.class)
    void olderSaveCopiesCurrentPageOrDraftUntilPageIsDeleted() {
        var boards = BoardManager.getInstance();
        var original = boards.getActivePage();
        int count = boards.getPages().size();
        try {
            var screen = new BoardScreen();
            screen.width = 340;
            screen.height = 220;
            var dialog = new RecentSavesDialog(screen);
            var author = UUID.randomUUID();
            client.updateCommitHistory(List.of(
                    new CommitLogEntry(2, author, "A", 1, "B", "First", 1, 0, 0),
                    new CommitLogEntry(3, author, "A", 2, "B", "Second", 1, 0, 1)));
            for (int revision = 2; revision <= 3; revision++) {
                var graph = new FlowGraph();
                graph.addNode(RecipeNode.create("Save " + revision, 20, 10, GTVoltageTier.LV));
                byte[] data = BlueprintCodec.compressTag(graph.serializeNBT());
                server.addOrUpdatePage(new TeamWorkspacePage("B", "Steel", revision, data));
                client.updateWorkspaceMeta(server.buildMetaPacket());
                client.applyPageData("B", revision, data);
            }
            var latest = client.getTeamGraph("B").getNodes().iterator().next();
            dialog.open();
            dialog.mouseClicked(290, 80, 0); // Older row
            var saved = boards.getActivePage();
            assertTrue(saved.getName().startsWith("Steel ("));
            assertFalse(saved.getName().contains("Rev#"));
            assertNotNull(saved.getGraph().getNode(latest.getId()));
            assertNotSame(latest, saved.getGraph().getNode(latest.getId()));

            client.setCurrentMode(ClientWorkspaceState.WorkspaceMode.TEAM);
            var draft = edit("B");
            dialog.open();
            dialog.mouseClicked(290, 80, 0);
            assertNotEquals(saved.getName(), boards.getActivePage().getName());
            assertNotNull(boards.getActivePage().getGraph().getNode(draft.getId()));
            assertNull(saved.getGraph().getNode(draft.getId()));
            assertTrue(client.isPageDirty("B"));

            server.removePage("B");
            client.updateWorkspaceMeta(server.buildMetaPacket());
            dialog.open();
            dialog.mouseClicked(290, 80, 0);
            assertTrue(dialog.isVisible());
            assertSame(draft, client.getTeamGraph("B").getNode(draft.getId()));
            assertEquals(count + 2, boards.getPages().size());
        } finally {
            while (boards.getPages().size() > count) boards.removePage(boards.getPages().get(count));
            boards.openPage(original);
        }
    }

    @Test
    void confirmedGraphEchoPreservesUndoUntilThePayloadChanges() {
        RecipeNode node = edit("page_main");
        FlowGraph graph = client.getTeamGraph("page_main");
        graph.getHistoryManager().record(new BoardCommand.AddNodesCommand(node, "Add"));
        client.autoCommitAndRelease();
        assertTrue(client.finishCommit(new S2CWorkspaceWriteResult(server.getTeamId(), "page_main",
                client.pendingCommitId("page_main"), 2, "")));
        byte[] saved = client.getRemotePage("page_main").getCompressedGraphData().clone();
        server.addOrUpdatePage(new TeamWorkspacePage("page_main", "Main", 2, saved));
        client.updateWorkspaceMeta(server.buildMetaPacket());
        client.applyPageData("page_main", 2, saved);

        assertFalse(client.isPageDirty("page_main"));
        assertSame(graph, client.getTeamGraph("page_main"));
        assertNotNull(graph.getHistoryManager().undo(graph));
        assertNull(graph.getNode(node.getId()));
        assertNotNull(graph.getHistoryManager().redo(graph));
        assertNotNull(graph.getNode(node.getId()));

        client.applyPageData("page_main", 2, new byte[0]);
        FlowGraph replacement = client.getTeamGraph("page_main");
        assertNull(replacement.getNode(node.getId()));
        assertFalse(replacement.getHistoryManager().canUndo());
    }

    @Test
    void lateJoinLoadsSavedSettingsAndLegacyDefaultsBeforeOpeningPages() {
        server.getPage("B").applySettings((byte) GTVoltageTier.HV.ordinal(), false);
        var legacy = server.getPage("page_main").toNBT();
        legacy.remove("DefaultVoltageTier");
        legacy.remove("AutoEquipEnergyHatches");
        server.addOrUpdatePage(TeamWorkspacePage.fromNBT(legacy));
        var restarted = TeamWorkspaceData.fromNBT(server.toNBT());
        client.clear();
        client.setCurrentMode(ClientWorkspaceState.WorkspaceMode.TEAM);
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            restarted.buildMetaPacket().encode(buffer);
            client.updateWorkspaceMeta(new S2CSyncWorkspaceMetaPacket(buffer));
            assertFalse(buffer.isReadable());
        } finally {
            buffer.release();
        }

        var main = client.getTeamPageAsBoardPage("page_main");
        assertNull(main.getDefaultVoltageTier());
        assertTrue(main.isAutoEquipEnergyHatches());
        client.applyPageData("B", 1, restarted.getPage("B").getCompressedGraphData());
        var other = client.getTeamPageAsBoardPage("B");
        assertEquals(GTVoltageTier.HV, other.getDefaultVoltageTier());
        assertFalse(other.isAutoEquipEnergyHatches());
    }

    @Test
    void metadataRefreshPreservesPendingSettingsAndUpdatesRollback() {
        var stale = server.buildMetaPacket();
        var page = client.getTeamPageAsBoardPage("B");
        page.setDefaultVoltageTier(GTVoltageTier.LV);
        client.syncPageSettingsIfTeamMode(page);
        UUID request = client.pendingSettingsId("B");
        server.getPage("B").applySettings((byte) GTVoltageTier.HV.ordinal(), false);
        server.getPage("B").setPageRevision(2);
        client.updateWorkspaceMeta(server.buildMetaPacket());
        assertEquals(GTVoltageTier.LV, client.getTeamPageAsBoardPage("B").getDefaultVoltageTier());
        client.rejectSettings(new S2CWorkspaceWriteResult(server.getTeamId(), "B", request,
                0, "gui.gtcalcboard.error.revision_conflict"));
        client.updateWorkspaceMeta(stale);
        assertEquals(GTVoltageTier.HV, client.getTeamPageAsBoardPage("B").getDefaultVoltageTier());
        assertFalse(client.getTeamPageAsBoardPage("B").isAutoEquipEnergyHatches());
    }

    @Test
    void refreshOfMainLeavesActiveDraftOnBIntact() {
        client.setActiveTeamPageId("B");
        RecipeNode draft = edit("B");
        server.addOrUpdatePage(new TeamWorkspacePage("page_main", "Main", 2, new byte[0]));
        client.updateWorkspaceMeta(server.buildMetaPacket());

        assertFalse(client.isPageLoaded("page_main"));
        assertTrue(client.isPageDirty("B"));
        assertNotNull(client.getTeamGraph("B").getNode(draft.getId()));
    }

    @Test
    void delayedConflictForMainPreservesBothDrafts() {
        RecipeNode main = edit("page_main");
        client.autoCommitAndRelease();
        server.addOrUpdatePage(new TeamWorkspacePage("page_main", "Main", 2, new byte[0]));
        var conflict = new S2CWorkspaceWriteResult(server.getTeamId(), "page_main",
                client.pendingCommitId("page_main"), 0, "gui.gtcalcboard.error.revision_conflict");
        client.setActiveTeamPageId("B");
        RecipeNode other = edit("B");

        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            conflict.encode(buffer);
            ClientPacketHandler.handleWriteResult(new S2CWorkspaceWriteResult(buffer));
        } finally {
            buffer.release();
        }
        client.updateWorkspaceMeta(server.buildMetaPacket());

        client.applyPageData("page_main", 2, new byte[0]);
        assertTrue(client.isPageDirty("page_main"));
        assertNull(client.pendingCommitId("page_main"));
        assertAll(
                () -> assertTrue(client.isPageDirty("B"), "B must still need saving"),
                () -> assertNotNull(client.getTeamGraph("B").getNode(other.getId()), "B lost its edit"),
                () -> assertNotNull(client.getTeamGraph("page_main").getNode(main.getId()), "Main lost its edit"));
    }

    @Test
    void lateSuccessCannotClearLaterEditOrItsRetry() {
        edit("page_main");
        client.autoCommitAndRelease();
        UUID first = client.pendingCommitId("page_main");
        assertTrue(client.isPageDirty("page_main"));
        RecipeNode later = edit("page_main");
        client.autoCommitAndRelease();
        assertEquals(first, client.pendingCommitId("page_main"));
        var success = new S2CWorkspaceWriteResult(server.getTeamId(), "page_main", first, 2, "");
        ClientPacketHandler.handleWriteResult(success);
        UUID second = client.pendingCommitId("page_main");
        assertNotNull(second);
        assertNotEquals(first, second);
        ClientPacketHandler.handleWriteResult(success);
        client.applyPageData("page_main", 2, new byte[0]);
        assertTrue(client.isPageDirty("page_main"));
        assertNotNull(client.getTeamGraph("page_main").getNode(later.getId()));
        ClientPacketHandler.handleWriteResult(new S2CWorkspaceWriteResult(server.getTeamId(), "page_main", second, 3, ""));
        assertFalse(client.isPageDirty("page_main"));
        assertEquals(3, client.getRemotePage("page_main").getPageRevision());
        client.applyPageData("page_main", 2, new byte[0]);
        assertNotNull(client.getTeamGraph("page_main").getNode(later.getId()));
    }

    @Test
    void lockDenialLeavesRetryableDraftAndUnrelatedSettingsAlone() {
        RecipeNode node = edit("page_main");
        client.autoCommitAndRelease();
        UUID request = client.pendingCommitId("page_main");
        client.syncPageSettingsIfTeamMode(client.getTeamPageAsBoardPage("B"));
        ClientPacketHandler.handleWriteResult(new S2CWorkspaceWriteResult(UUID.randomUUID(), "page_main", request, 2, ""));
        assertEquals(request, client.pendingCommitId("page_main"));
        ClientPacketHandler.handleWriteResult(new S2CWorkspaceWriteResult(server.getTeamId(), "page_main", request,
                0, "gui.gtcalcboard.error.locked_by_other"));
        assertTrue(client.isPageDirty("page_main"));
        assertNull(client.pendingCommitId("page_main"));
        assertNotNull(client.pendingSettingsId("B"));
        client.autoCommitAndRelease();
        assertNotEquals(request, client.pendingCommitId("page_main"));
        assertNotNull(client.getTeamGraph("page_main").getNode(node.getId()));
    }

    @Test
    void settingsRejectionRollsBackOnlyItsOwnPageAndOperation() {
        var page = client.getTeamPageAsBoardPage("page_main");
        page.setDefaultVoltageTier(GTVoltageTier.LV);
        client.syncPageSettingsIfTeamMode(page);
        UUID first = client.pendingSettingsId("page_main");
        page.setDefaultVoltageTier(GTVoltageTier.HV);
        client.syncPageSettingsIfTeamMode(page);
        client.syncPageSettingsIfTeamMode(client.getTeamPageAsBoardPage("B"));
        ClientPacketHandler.handleUpdatePageSettings(new UpdatePageSettingsPacket(first, server.getTeamId(),
                "page_main", 2, GTVoltageTier.LV.ordinal(), true));
        UUID second = client.pendingSettingsId("page_main");
        assertNotEquals(first, second);
        assertEquals(GTVoltageTier.HV, client.getTeamPageAsBoardPage("page_main").getDefaultVoltageTier());
        ClientPacketHandler.handleWriteResult(new S2CWorkspaceWriteResult(server.getTeamId(), "page_main", second,
                0, "gui.gtcalcboard.error.access_denied"));
        assertEquals(GTVoltageTier.LV, client.getTeamPageAsBoardPage("page_main").getDefaultVoltageTier());
        assertNotNull(client.pendingSettingsId("B"));
    }

    @Test
    void ongoingEditSurvivesSuccessEvenWithoutAnotherPermissionCheck() {
        edit("page_main");
        client.autoCommitAndRelease();
        UUID request = client.pendingCommitId("page_main");
        RecipeNode later = RecipeNode.create("later", 5, 5, GTVoltageTier.LV);
        client.getTeamGraph("page_main").addNode(later);
        ClientPacketHandler.handleWriteResult(new S2CWorkspaceWriteResult(server.getTeamId(), "page_main", request, 2, ""));
        assertTrue(client.isPageDirty("page_main"));
        assertNull(client.pendingCommitId("page_main"));
        client.applyPageData("page_main", 2, client.getRemotePage("page_main").getCompressedGraphData());
        assertNotNull(client.getTeamGraph("page_main").getNode(later.getId()));
    }

    @Test
    void settingsConfirmationReleasesQueuedAutosave() {
        edit("page_main");
        client.syncPageSettingsIfTeamMode(client.getTeamPageAsBoardPage("page_main"));
        client.autoCommitAndRelease();
        assertNull(client.pendingCommitId("page_main"));
        ClientPacketHandler.handleUpdatePageSettings(new UpdatePageSettingsPacket(client.pendingSettingsId("page_main"),
                server.getTeamId(), "page_main", 2, GTVoltageTier.LV.ordinal(), true));
        assertNotNull(client.pendingCommitId("page_main"));
        assertTrue(client.isPageDirty("page_main"));
    }

    @Test
    void manualSaveUsesTheSameDraftAndIgnoresRepliesForAnotherPage() {
        RecipeNode node = edit("page_main");
        client.overwriteTeamPage(client.activeOverwriteTarget(), client.getActiveTeamGraph(), "save", "gui.gtcalcboard.toast.saved_to_team");
        UUID request = client.pendingCommitId("page_main");
        assertNotNull(request);
        ClientPacketHandler.handleWriteResult(new S2CWorkspaceWriteResult(server.getTeamId(), "B", request, 2, ""));
        assertTrue(client.isPageDirty("page_main"));
        ClientPacketHandler.handleWriteResult(new S2CWorkspaceWriteResult(server.getTeamId(), "page_main", request, 2, ""));
        assertFalse(client.isPageDirty("page_main"));
        assertNotNull(client.getActiveTeamGraph().getNode(node.getId()));
    }
}
