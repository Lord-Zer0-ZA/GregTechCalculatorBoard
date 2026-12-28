package com.gtceu.calcboard.network.packet.c2s;

import com.gtceu.calcboard.api.history.BoardCommand;
import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.storage.BlueprintCodec;
import com.gtceu.calcboard.api.storage.BlueprintPackage;
import com.gtceu.calcboard.api.storage.BoardManager;
import com.gtceu.calcboard.api.storage.NodeClipboard;
import com.gtceu.calcboard.api.storage.PageType;
import com.gtceu.calcboard.client.gui.BoardScreen;
import com.gtceu.calcboard.client.gui.BoardTeamSyncCoordinator;
import com.gtceu.calcboard.client.gui.dialog.ImportBlueprintDialog;
import com.gtceu.calcboard.client.gui.widget.NodeWidget;
import com.gtceu.calcboard.testutil.MinecraftBootstrapExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import com.gtceu.calcboard.api.team.TeamWorkspacePage;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import com.gtceu.calcboard.client.team.ClientWorkspaceState;
import com.gtceu.calcboard.client.team.RecordingWorkspace;
import com.gtceu.calcboard.network.packet.s2c.ClientPacketHandler;
import com.gtceu.calcboard.network.packet.s2c.S2CWorkspaceWriteResult;
import com.gtceu.calcboard.network.packet.s2c.S2CWorkspaceErrorPacket;
import com.gtceu.calcboard.server.storage.ServerChunkedPayloadAssembler;
import com.gtceu.calcboard.server.storage.TeamWorkspaceData;
import com.gtceu.calcboard.server.storage.WorkspaceLockManager;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static com.gtceu.calcboard.network.packet.c2s.C2SUpdateWorkspaceMetadataPacket.Operation.*;
import static com.gtceu.calcboard.network.packet.c2s.C2SUpdateWorkspaceMetadataPacket.Result.*;
import static org.junit.jupiter.api.Assertions.*;

class WorkspaceMetadataUpdateTest {

    @Test
    @ExtendWith(MinecraftBootstrapExtension.class)
    void teamEditsRespectLocksAndSurviveCloseAndReload() throws ReflectiveOperationException {
        checkTeamEdit(screen -> screen.deleteSelection(), 0);
        checkTeamEdit(screen -> screen.cutSelection(), 0);
        checkTeamEdit(screen -> screen.removeNode(new NodeWidget(screen.getGraph().getNodes().get(0))), 0);
        checkTeamEdit(screen -> screen.pasteSelection(20, 20), 2);
        checkTeamEdit(screen -> screen.duplicateSelection(), 2);
        checkTeamEdit(screen -> screen.undo(), 0);
        checkTeamEdit(screen -> screen.redo(), 2);
    }

    private void checkTeamEdit(Consumer<BoardScreen> edit, int expectedCount) throws ReflectiveOperationException {
        var server = new TeamWorkspaceData(UUID.randomUUID(), "Team");
        var page = server.getPage("page_main");
        var saved = new FlowGraph();
        saved.addNode(RecipeNode.create("Saved", 20, 10, GTVoltageTier.LV));
        page.setCompressedGraphData(BlueprintCodec.compressTag(saved.serializeNBT()));
        var uploads = new ArrayList<C2SChunkedCommitPacket>();
        var client = new RecordingWorkspace(uploads);
        var previous = ClientWorkspaceState.getInstance();
        var singleton = ClientWorkspaceState.class.getDeclaredField("instance");
        singleton.setAccessible(true);
        singleton.set(null, client);
        try {
            client.updateWorkspaceMeta(server.buildMetaPacket());
            client.setCurrentMode(ClientWorkspaceState.WorkspaceMode.TEAM);
            client.applyPageData("page_main", page.getPageRevision(), page.getCompressedGraphData());
            var screen = new BoardScreen();
            var graph = screen.getGraph();
            var history = graph.getHistoryManager();
            screen.undo();
            screen.redo();
            screen.deleteSelection();
            assertFalse(client.isPageDirty("page_main"));

            var node = graph.getNodes().get(0);
            screen.getSelectionModel().select(node.getId(), false);
            NodeClipboard.getInstance().copy(graph, Set.of(node.getId()));
            screen.recordCommand(new BoardCommand.AddNodesCommand(node, "Saved"));
            var extra = RecipeNode.create("Extra", 20, 10, GTVoltageTier.LV);
            graph.addNode(extra);
            screen.recordCommand(new BoardCommand.AddNodesCommand(extra, "Extra"));
            history.undo(graph);
            var undo = history.peekUndo();
            var redo = history.peekRedo();

            var remote = client.getRemotePage("page_main");
            remote.setLockHolderUUID(UUID.randomUUID());
            remote.setLockHolderName("Other");
            remote.setLockExpiresTimestamp(Long.MAX_VALUE);
            edit.accept(screen);
            assertEquals(List.of(node), graph.getNodes());
            assertSame(undo, history.peekUndo());
            assertSame(redo, history.peekRedo());
            assertFalse(client.isPageDirty("page_main"));

            remote.setLockExpiresTimestamp(0);
            edit.accept(screen);
            assertTrue(client.isPageDirty("page_main"));
            assertEquals(expectedCount, graph.getNodes().size());
            new BoardTeamSyncCoordinator().onScreenClosed();
            assertEquals("", receive(uploads).applyGraph(server).errorKey());
            var fresh = new RecordingWorkspace(new ArrayList<>());
            fresh.updateWorkspaceMeta(server.buildMetaPacket());
            fresh.applyPageData("page_main", page.getPageRevision(), page.getCompressedGraphData());
            var reloaded = fresh.getActiveTeamGraph();
            assertEquals(expectedCount, reloaded.getNodes().size());
            for (var edited : graph.getNodes()) assertNotNull(reloaded.getNode(edited.getId()));
        } finally {
            NodeClipboard.getInstance().copy(null, Set.of());
            singleton.set(null, previous);
        }
    }

    @Test
    @ExtendWith(MinecraftBootstrapExtension.class)
    void toolbarOverwriteRequiresPermissionAndSurvivesCloseAndReload() throws ReflectiveOperationException {
        var server = new TeamWorkspaceData(UUID.randomUUID(), "Team");
        var page = server.getPage("page_main");
        var uploads = new ArrayList<C2SChunkedCommitPacket>();
        var client = new RecordingWorkspace(uploads);
        var previous = ClientWorkspaceState.getInstance();
        var singleton = ClientWorkspaceState.class.getDeclaredField("instance");
        singleton.setAccessible(true);
        singleton.set(null, client);
        try {
            client.updateWorkspaceMeta(server.buildMetaPacket());
            client.setCurrentMode(ClientWorkspaceState.WorkspaceMode.TEAM);
            client.applyPageData("page_main", page.getPageRevision(), new byte[0]);
            var screen = new BoardScreen();
            screen.width = 330;
            screen.height = 225;
            var dialog = new ImportBlueprintDialog(screen);
            var graph = new FlowGraph();
            var node = RecipeNode.create("Imported", 20, 10, GTVoltageTier.LV);
            graph.addNode(node);
            var blueprint = new BlueprintPackage(null, graph, 12, 34, 1);
            var remote = client.getRemotePage("page_main");
            remote.setLockHolderUUID(UUID.randomUUID());
            remote.setLockHolderName("Other");
            remote.setLockExpiresTimestamp(Long.MAX_VALUE);
            dialog.open(blueprint);
            assertTrue(dialog.mouseClicked(200, 165, 0));
            assertFalse(client.isPageDirty("page_main"));
            assertTrue(screen.getGraph().getNodes().isEmpty());

            remote.setLockExpiresTimestamp(0);
            dialog.open(blueprint);
            remote.incrementRevision();
            dialog.mouseClicked(200, 165, 0);
            assertFalse(client.isPageDirty("page_main"));
            assertTrue(screen.getGraph().getNodes().isEmpty());

            remote.setPageRevision(page.getPageRevision());
            dialog.open(blueprint);
            dialog.mouseClicked(200, 165, 0);
            assertTrue(client.isPageDirty("page_main"));
            new BoardTeamSyncCoordinator().onScreenClosed();
            assertEquals("", receive(uploads).applyGraph(server).errorKey());
            var fresh = new RecordingWorkspace(new ArrayList<>());
            fresh.updateWorkspaceMeta(server.buildMetaPacket());
            fresh.applyPageData("page_main", page.getPageRevision(), page.getCompressedGraphData());
            assertNotNull(fresh.getActiveTeamGraph().getNode(node.getId()));
        } finally {
            singleton.set(null, previous);
        }
    }

    @Test
    @ExtendWith(MinecraftBootstrapExtension.class)
    void toolbarNewPageOpensAPersonalCopyWithoutChangingTeamViewport() {
        var client = ClientWorkspaceState.getInstance();
        var boards = BoardManager.getInstance();
        var original = boards.getActivePage();
        client.clear();
        try {
            client.updateWorkspaceMeta(new TeamWorkspaceData(UUID.randomUUID(), "Team").buildMetaPacket());
            client.setCurrentMode(ClientWorkspaceState.WorkspaceMode.TEAM);
            var screen = new BoardScreen();
            screen.setPanX(42);
            var dialog = new ImportBlueprintDialog(screen);
            var graph = new FlowGraph();
            var node = RecipeNode.create("Imported", 20, 10, GTVoltageTier.LV);
            graph.addNode(node);
            dialog.open(new BlueprintPackage(null, graph, 12, 34, 1));
            dialog.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER, 0, 0);
            assertFalse(client.isTeamMode());
            assertNotSame(original, boards.getActivePage());
            assertNotNull(screen.getGraph().getNode(node.getId()));
            assertEquals(12, boards.getActivePage().getPanX());
            assertEquals(42, client.getPageViewport("page_main").panX());
            assertFalse(client.isPageDirty("page_main"));
            assertTrue(client.getActiveTeamGraph().getNodes().isEmpty());
        } finally {
            client.clear();
            if (boards.getActivePage() != original) boards.removePage(boards.getActivePage());
            boards.openPage(original);
        }
    }

    @Test
    void personalExportOverwritesOnlyTheSelectedTeamPage() {
        var server = new TeamWorkspaceData(UUID.randomUUID(), "Team");
        var main = server.getPage("page_main");
        var original = RecipeNode.create("Main", 20, 10, GTVoltageTier.LV);
        var graph = new FlowGraph();
        graph.addNode(original);
        main.setCompressedGraphData(BlueprintCodec.compressTag(graph.serializeNBT()));
        var page = new TeamWorkspacePage("B", "Steel", "Factory", 5, new byte[0]);
        server.addOrUpdatePage(page);
        var uploads = new ArrayList<C2SChunkedCommitPacket>();
        var client = new RecordingWorkspace(uploads);
        client.updateWorkspaceMeta(server.buildMetaPacket());
        client.setCurrentMode(ClientWorkspaceState.WorkspaceMode.TEAM);
        client.setActiveTeamPageId("B");
        client.setCurrentMode(ClientWorkspaceState.WorkspaceMode.LOCAL);
        var target = client.activeOverwriteTarget();
        assertEquals("Steel", target.title());
        var personal = new FlowGraph();
        var furnace = RecipeNode.create("Furnace", 20, 10, GTVoltageTier.LV);
        personal.addNode(furnace);
        client.overwriteTeamPage(target, personal, "export", "saved");
        assertEquals("", receive(uploads).applyGraph(server).errorKey());
        assertEquals(6, page.getPageRevision());
        client.overwriteTeamPage(target, personal, "retry", "saved");
        assertEquals("gui.gtcalcboard.error.revision_conflict", receive(uploads).applyGraph(server).errorKey());
        assertEquals("Steel", page.getTitle());
        assertEquals("Factory", page.getFolderPath());
        assertNotNull(FlowGraph.deserializeNBT(BlueprintCodec.decompressTag(page.getCompressedGraphData())).getNode(furnace.getId()));
        assertNotNull(FlowGraph.deserializeNBT(BlueprintCodec.decompressTag(main.getCompressedGraphData())).getNode(original.getId()));
    }

    @Test
    void overwriteCannotFollowAChangedDestination() {
        var server = new TeamWorkspaceData(UUID.randomUUID(), "Team");
        var page = new TeamWorkspacePage("B", "Steel", 5, new byte[0]);
        server.addOrUpdatePage(page);
        var uploads = new ArrayList<C2SChunkedCommitPacket>();
        var client = new RecordingWorkspace(uploads);
        client.updateWorkspaceMeta(server.buildMetaPacket());
        client.setActiveTeamPageId("B");
        var target = client.activeOverwriteTarget();
        var graph = new FlowGraph();
        page.setTitle("Renamed");
        client.updateWorkspaceMeta(server.buildMetaPacket());
        client.overwriteTeamPage(target, graph, "export", "saved");
        target = client.activeOverwriteTarget();
        page.incrementRevision();
        client.updateWorkspaceMeta(server.buildMetaPacket());
        client.overwriteTeamPage(target, graph, "export", "saved");
        target = client.activeOverwriteTarget();
        client.setActiveTeamPageId("page_main");
        client.overwriteTeamPage(target, graph, "export", "saved");
        client.setActiveTeamPageId("B");
        client.setCurrentTeamId(UUID.randomUUID());
        client.updateRemotePages(List.of(page));
        client.setActiveTeamPageId("B");
        client.overwriteTeamPage(target, graph, "export", "saved");
        target = client.activeOverwriteTarget();
        client.markPageDirty("B");
        client.overwriteTeamPage(target, graph, "export", "saved");
        assertTrue(client.isPageDirty("B"));
        client.removeTeamPage("B");
        client.overwriteTeamPage(target, graph, "export", "saved");
        assertTrue(uploads.isEmpty());
    }

    @Test
    void staleClientCanRenameWithoutReplacingNewerGraphOrInvalidatingFreshCache() {
        UUID teamId = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        TeamWorkspaceData workspace = new TeamWorkspaceData(teamId, "Team");
        FlowGraph graph = new FlowGraph();
        byte[] oldData = BlueprintCodec.compressTag(graph.serializeNBT());
        RecipeNode bobsNode = RecipeNode.create("Bob's new machine", 20, 10, GTVoltageTier.LV);
        graph.addNode(bobsNode);
        byte[] newData = BlueprintCodec.compressTag(graph.serializeNBT());
        TeamWorkspacePage serverPage = new TeamWorkspacePage("module", "Old title", "Factory", 5, newData);
        serverPage.setPageType(PageType.MODULE);
        serverPage.setParentPageId("page_main");
        serverPage.setParentModuleNodeId("module-node");
        workspace.addOrUpdatePage(serverPage);

        ClientWorkspaceState client = ClientWorkspaceState.getInstance();
        client.clear();
        try {
            client.updateRemotePages(List.of(new TeamWorkspacePage("page_main", "Main"),
                    new TeamWorkspacePage("module", "Old title", 4, oldData)));
            assertTrue(client.isPageLoaded("module"));
            client.updateWorkspaceMeta(workspace.buildMetaPacket());
            assertFalse(client.isPageLoaded("module"));
            assertEquals(0, client.getRemotePage("module").getCompressedGraphData().length);

            var rename = new C2SUpdateWorkspaceMetadataPacket(teamId, RENAME_PAGE, "module", "Renamed");
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                rename.encode(buf);
                var decoded = new C2SUpdateWorkspaceMetadataPacket(buf);
                assertEquals(rename, decoded);
                assertEquals(UPDATED, decoded.apply(workspace, alice, "Alice", id -> true));
            } finally {
                buf.release();
            }
            assertEquals("Renamed", serverPage.getTitle());
            assertEquals("Factory", serverPage.getFolderPath());
            assertEquals(5, serverPage.getPageRevision());
            assertEquals(PageType.MODULE, serverPage.getPageType());
            assertEquals("page_main", serverPage.getParentPageId());
            assertEquals("module-node", serverPage.getParentModuleNodeId());
            assertArrayEquals(newData, serverPage.getCompressedGraphData());

            client.applyPageData("module", 5, serverPage.getCompressedGraphData());
            FlowGraph loaded = client.getTeamGraph("module");
            assertEquals(bobsNode.getId(), loaded.getNodes().iterator().next().getId());
            client.updateWorkspaceMeta(workspace.buildMetaPacket());
            assertEquals("Renamed", client.getRemotePage("module").getTitle());
            assertTrue(client.isPageLoaded("module"));
            assertSame(loaded, client.getTeamGraph("module"));

            // A save already in flight can still carry the old title and default hierarchy.
            var direct = new C2SCommitWorkspacePacket(teamId, "module", "Old title", 5, "save", newData, 0, 0, 0);
            assertEquals("", direct.applyGraph(workspace).errorKey());
            assertEquals(6, serverPage.getPageRevision());
            assertEquals("Renamed", serverPage.getTitle());
            assertEquals("Factory", serverPage.getFolderPath());
            assertEquals(PageType.MODULE, serverPage.getPageType());
            assertEquals("page_main", serverPage.getParentPageId());
            assertEquals("module-node", serverPage.getParentModuleNodeId());
        } finally {
            client.clear();
        }
    }

    @Test
    void moduleAutosaveSurvivesPageSwitchAndReconnect() {
        checkModuleSave(false);
    }

    @Test
    void splitModuleAutosaveSurvivesPageSwitchAndReconnect() {
        checkModuleSave(true);
    }

    private void checkModuleSave(boolean split) {
        var server = new TeamWorkspaceData(UUID.randomUUID(), "Team");
        var uploads = new ArrayList<C2SChunkedCommitPacket>();
        var client = new RecordingWorkspace(uploads);
        client.updateWorkspaceMeta(server.buildMetaPacket());
        client.setCurrentMode(ClientWorkspaceState.WorkspaceMode.TEAM);
        var module = new TeamWorkspacePage("module", "Steel", "Factory", 1, new byte[0]);
        module.setPageType(PageType.MODULE);
        module.setParentPageId("page_main");
        module.setParentModuleNodeId("steel-node");
        client.addTeamPage(module, new FlowGraph());
        var created = receive(uploads).applyGraph(server);
        assertEquals("", created.errorKey());
        assertTrue(client.finishCommit(created));
        client.setActiveTeamPageId("module");
        FlowGraph graph = client.getActiveTeamGraph();
        var edit = RecipeNode.create("Furnace", 20, 10, GTVoltageTier.LV);
        graph.addNode(edit);
        if (split) {
            // Keep each NBT string below the UTF limit while exceeding 512 KiB compressed.
            var random = new Random(6);
            byte[] noise = new byte[32000];
            for (int i = 0; i < 18; i++) {
                random.nextBytes(noise);
                graph.addNode(RecipeNode.create(Base64.getEncoder().encodeToString(noise), 20, 10, GTVoltageTier.LV));
            }
        }
        client.markPageDirty("module");
        client.autoCommitAndRelease();
        client.setActiveTeamPageId("page_main");
        assertEquals(split ? 2 : 1, uploads.size());
        var commit = receive(uploads);
        server.getPage("module").applySettings((byte) GTVoltageTier.MV.ordinal(), false);
        assertTrue(client.finishCommit(commit.applyGraph(server)));
        assertFalse(client.isPageDirty("module"));

        server = TeamWorkspaceData.fromNBT(server.toNBT());
        client.clear();
        client.updateWorkspaceMeta(server.buildMetaPacket());
        assertEquals(created.revision() + 1, server.getPage("module").getPageRevision());
        client.applyPageData("module", created.revision() + 1, server.getPage("module").getCompressedGraphData());
        var page = client.getTeamPageAsBoardPage("module");
        assertEquals(PageType.MODULE, page.getPageType());
        assertEquals("Factory", page.getFolderPath());
        assertEquals(GTVoltageTier.MV, page.getDefaultVoltageTier());
        assertFalse(page.isAutoEquipEnergyHatches());
        assertEquals("page_main", page.getParentPageId());
        assertEquals("steel-node", page.getParentModuleNodeId());
        assertNotNull(client.getTeamGraph("module").getNode(edit.getId()));

        client.saveToTeam("module", "Steel", client.getTeamGraph("module"), "save", "saved");
        assertEquals("", receive(uploads).applyGraph(server).errorKey());
    }

    @Test
    void deleteChecksSnapshotAndLockForEachPageAndKeepsOneVisiblePage() {
        UUID team = UUID.randomUUID(), admin = UUID.randomUUID(), editor = UUID.randomUUID();
        var server = new TeamWorkspaceData(team, "Team");
        var b = new TeamWorkspacePage("B", "Steel");
        var module = new TeamWorkspacePage("child", "Module");
        module.setPageType(PageType.MODULE);
        server.addOrUpdatePage(b);
        server.addOrUpdatePage(module);
        var client = new RecordingWorkspace(new ArrayList<>());
        client.updateWorkspaceMeta(server.buildMetaPacket());
        var stale = client.captureDelete("B");
        b.incrementRevision();
        client.updateWorkspaceMeta(server.buildMetaPacket());
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            stale.encode(buf);
            assertEquals("gui.gtcalcboard.error.revision_conflict", new C2SDeleteTeamPagePacket(buf).delete(server, admin));
        } finally {
            buf.release();
        }

        var selection = List.of(client.captureDelete("B"), client.captureDelete("page_main"));
        var locks = WorkspaceLockManager.getInstance();
        assertTrue(locks.acquireLock(team, "B", editor, "Editor"));
        try {
            assertEquals("gui.gtcalcboard.error.locked_by_other", selection.get(0).delete(server, admin));
            assertSame(b, server.getPage("B"));
            assertEquals(editor, locks.getLock(team, "B").getHolderUUID());
            assertEquals("", selection.get(1).delete(server, admin));
            assertNull(server.getPage("page_main"));
            client.updateWorkspaceMeta(server.buildMetaPacket());
            assertEquals("B", client.getActiveTeamPageId());
            assertEquals("gui.gtcalcboard.error.cannot_delete_last_page", selection.get(0).delete(server, editor));
            assertEquals("", client.captureDelete("child").delete(server, editor));
        } finally {
            locks.releaseLock(team, "B", editor);
        }
    }

    @Test
    void undoRestoresDeletedModuleWithoutReusingItsRevision() {
        var server = new TeamWorkspaceData(UUID.randomUUID(), "Team");
        var module = new TeamWorkspacePage("child", "Steel", 1, new byte[0]);
        module.setPageType(PageType.MODULE);
        module.setParentPageId("page_main");
        module.setParentModuleNodeId("steel-node");
        module.applySettings((byte) GTVoltageTier.HV.ordinal(), false);
        server.addOrUpdatePage(module);
        var uploads = new ArrayList<C2SChunkedCommitPacket>();
        var client = new RecordingWorkspace(uploads);
        client.updateWorkspaceMeta(server.buildMetaPacket());
        client.applyPageData("child", 1, new byte[0]);
        var snapshot = client.getTeamPageAsBoardPage("child");
        var deletion = client.captureDelete("child");
        client.removeModuleSubPage("child");
        assertEquals("", deletion.delete(server, UUID.randomUUID()));
        client.restoreModuleSubPage(snapshot);
        assertEquals(0, uploads.get(0).getRevision());
        var result = receive(uploads).applyGraph(server);
        assertTrue(result.revision() > 1);
        assertTrue(client.finishCommit(result));
        assertFalse(client.isPageDirty("child"));
        server = TeamWorkspaceData.fromNBT(server.toNBT());
        var restored = server.getPage("child");
        assertTrue(restored.isModuleSubPage());
        assertEquals("page_main", restored.getParentPageId());
        assertEquals("steel-node", restored.getParentModuleNodeId());
        var fresh = new RecordingWorkspace(new ArrayList<>());
        for (var viewer : List.of(client, fresh)) {
            viewer.updateWorkspaceMeta(server.buildMetaPacket());
            viewer.applyPageData("child", restored.getPageRevision(), restored.getCompressedGraphData());
            var child = viewer.getTeamPageAsBoardPage("child");
            assertEquals(GTVoltageTier.HV, child.getDefaultVoltageTier());
            assertFalse(child.isAutoEquipEnergyHatches());
        }
    }

    @Test
    void delayedSavesCannotRecreateDeletedPageOrOverwriteRestoredCopy() {
        UUID team = UUID.randomUUID();
        var server = new TeamWorkspaceData(team, "Team");
        server.addOrUpdatePage(new TeamWorkspacePage("B", "Steel", 5, new byte[0]));
        var uploads = new ArrayList<C2SChunkedCommitPacket>();
        var client = new RecordingWorkspace(uploads);
        client.updateWorkspaceMeta(server.buildMetaPacket());
        client.setCurrentMode(ClientWorkspaceState.WorkspaceMode.TEAM);
        client.setActiveTeamPageId("B");
        client.applyPageData("B", 5, new byte[0]);
        var edit = RecipeNode.create("Furnace", 20, 10, GTVoltageTier.LV);
        client.getTeamGraph("B").addNode(edit);
        client.markPageDirty("B");
        client.autoCommitAndRelease();
        var delayed = receive(uploads);
        var direct = new C2SCommitWorkspacePacket(team, "B", "Steel", 5, "save", new byte[]{1}, 0, 0, 0);
        var delete = client.captureDelete("B");
        assertEquals("", delete.delete(server, UUID.randomUUID()));
        client.updateWorkspaceMeta(server.buildMetaPacket());
        String conflict = "gui.gtcalcboard.error.revision_conflict";
        assertEquals(conflict, direct.applyGraph(server).errorKey());
        var rejection = delayed.applyGraph(server);
        assertEquals(conflict, rejection.errorKey());
        assertTrue(client.finishCommit(rejection));
        assertTrue(client.isPageDirty("B"));
        assertNotNull(client.getTeamGraph("B").getNode(edit.getId()));
        assertNull(server.getPage("B"));

        server = TeamWorkspaceData.fromNBT(server.toNBT());
        var settings = new TeamWorkspacePage.Settings((byte) GTVoltageTier.HV.ordinal(), false);
        var restore = new C2SCommitWorkspacePacket(UUID.randomUUID(), team, "B", "Steel", "", 0, "restore",
                new byte[]{2}, 0, 0, 0, "STANDARD", "", "", settings);
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            restore.encode(buf);
            restore = new C2SCommitWorkspacePacket(buf);
        } finally {
            buf.release();
        }
        assertTrue(restore.applyGraph(server).revision() > 5);
        assertEquals(settings, TeamWorkspacePage.Settings.of(server.getPage("B")));
        assertEquals(conflict, restore.applyGraph(server).errorKey());
        assertEquals(conflict, direct.applyGraph(server).errorKey());
        assertEquals(conflict, delayed.applyGraph(server).errorKey());
        assertEquals(conflict, delete.delete(server, UUID.randomUUID()));
        assertArrayEquals(new byte[]{2}, server.getPage("B").getCompressedGraphData());
    }

    private static C2SCommitWorkspacePacket receive(List<C2SChunkedCommitPacket> uploads) {
        UUID player = UUID.randomUUID();
        C2SCommitWorkspacePacket result = null;
        for (var sent : uploads) {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                sent.encode(buf);
                var chunk = new C2SChunkedCommitPacket(buf);
                var transfer = new ServerChunkedPayloadAssembler.Transfer(
                        chunk.getTeamId(), player, chunk.getPageId(), chunk.getTransferId());
                byte[] data = ServerChunkedPayloadAssembler.appendChunk(transfer, chunk.getChunkIndex(),
                        chunk.getTotalChunks(), chunk.getChunkData());
                if (data != null) result = chunk.assembledCommit(data);
            } finally {
                buf.release();
            }
        }
        uploads.clear();
        assertNotNull(result);
        return result;
    }

    @Test
    void folderOperationsUseServerPagesAndCheckAllLocksBeforeMoving() {
        UUID teamId = UUID.randomUUID();
        UUID editor = UUID.randomUUID();
        TeamWorkspaceData workspace = new TeamWorkspaceData(teamId, "Team");
        byte[] data = {1, 2, 3};
        TeamWorkspacePage root = new TeamWorkspacePage("root", "Root", "Factory", 4, data);
        TeamWorkspacePage nested = new TeamWorkspacePage("nested", "Nested", "Factory/Steel", 7, data);
        TeamWorkspacePage sibling = new TeamWorkspacePage("sibling", "Sibling", "Factory2", 2, data);
        for (TeamWorkspacePage page : List.of(root, nested, sibling)) {
            workspace.addOrUpdatePage(page);
        }

        var move = new C2SUpdateWorkspaceMetadataPacket(teamId, MOVE_FOLDER, "Factory", "Archive/Factory");
        assertEquals(LOCKED, move.apply(workspace, editor, "Alice", id -> !id.equals("nested")));
        assertEquals("Factory", root.getFolderPath());
        assertEquals("Factory/Steel", nested.getFolderPath());
        assertTrue(workspace.getCommitHistory().isEmpty());

        assertEquals(UPDATED, move.apply(workspace, editor, "Alice", id -> true));
        assertEquals("Archive/Factory", root.getFolderPath());
        assertEquals("Archive/Factory/Steel", nested.getFolderPath());
        assertEquals("Factory2", sibling.getFolderPath());

        var removeFolder = new C2SUpdateWorkspaceMetadataPacket(teamId, UNFILE_FOLDER, "Archive/Factory", "");
        assertEquals(UPDATED, removeFolder.apply(workspace, editor, "Alice", id -> true));
        assertEquals("", root.getFolderPath());
        assertEquals("", nested.getFolderPath());
        var movePage = new C2SUpdateWorkspaceMetadataPacket(teamId, MOVE_PAGE, "nested", "Steel");
        assertEquals(UPDATED, movePage.apply(workspace, editor, "Alice", id -> true));
        assertEquals("Steel", nested.getFolderPath());
        assertEquals("Nested", nested.getTitle());
        assertEquals(7, nested.getPageRevision());
        assertArrayEquals(data, nested.getCompressedGraphData());
    }

    @Test
    void rejectedMetadataEditDoesNotRollBackPendingPageSettings() {
        ClientWorkspaceState client = ClientWorkspaceState.getInstance();
        client.clear();
        try {
            TeamWorkspacePage page = new TeamWorkspacePage("page_main", "Main");
            client.setCurrentTeamId(UUID.randomUUID());
            client.updateRemotePages(List.of(page));
            client.setCurrentMode(ClientWorkspaceState.WorkspaceMode.TEAM);
            client.markPageDirty("page_main");
            var editedSettings = client.getTeamPageAsBoardPage("page_main");
            editedSettings.setDefaultVoltageTier(GTVoltageTier.LV);
            editedSettings.setAutoEquipEnergyHatches(false);
            client.syncPageSettingsIfTeamMode(editedSettings);
            var error = new S2CWorkspaceErrorPacket(423, "gui.gtcalcboard.error.locked_by_other", true);
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                error.encode(buf);
                ClientPacketHandler.handleError(new S2CWorkspaceErrorPacket(buf));
            } finally {
                buf.release();
            }
            assertEquals(GTVoltageTier.LV.ordinal(), page.getDefaultVoltageTierOrdinal());
            assertFalse(page.isAutoEquipEnergyHatches());
            assertTrue(client.getPendingSnapshotPageIds().contains("page_main"));
            assertTrue(client.isPageDirty("page_main"));
        } finally {
            client.clear();
        }
    }

    @Test
    void directAndAssembledCommitsReplyToTheOriginalRequest() {
        UUID team = UUID.randomUUID();
        var workspace = new TeamWorkspaceData(team, "Team");
        var direct = new C2SCommitWorkspacePacket(team, "page_main", "Main", 1, "save", new byte[]{1}, 0, 0, 0);
        assertEquals(new S2CWorkspaceWriteResult(team, "page_main", direct.getRequestId(), 2, ""),
                direct.applyGraph(workspace));

        UUID transfer = UUID.randomUUID();
        var chunk = new C2SChunkedCommitPacket(transfer, team, "page_main", "Main", 1, "late",
                1, 2, new byte[]{3}, 0, 0, 0);
        var rejected = chunk.assembledCommit(new byte[]{2, 3}).applyGraph(workspace);
        assertEquals(new S2CWorkspaceWriteResult(team, "page_main", transfer, 0,
                "gui.gtcalcboard.error.revision_conflict"), rejected);
        assertArrayEquals(new byte[]{1}, workspace.getPage("page_main").getCompressedGraphData());
        assertEquals(2, workspace.getPage("page_main").getPageRevision());
    }
}
