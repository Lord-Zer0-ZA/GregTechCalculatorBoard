package com.gtceu.calcboard.network.packet.c2s;

import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.storage.BlueprintCodec;
import com.gtceu.calcboard.api.storage.PageType;
import com.gtceu.calcboard.api.team.TeamWorkspacePage;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import com.gtceu.calcboard.client.team.ClientWorkspaceState;
import com.gtceu.calcboard.network.packet.s2c.ClientPacketHandler;
import com.gtceu.calcboard.network.packet.s2c.S2CWorkspaceWriteResult;
import com.gtceu.calcboard.network.packet.s2c.S2CWorkspaceErrorPacket;
import com.gtceu.calcboard.server.storage.TeamWorkspaceData;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static com.gtceu.calcboard.network.packet.c2s.C2SUpdateWorkspaceMetadataPacket.Operation.*;
import static com.gtceu.calcboard.network.packet.c2s.C2SUpdateWorkspaceMetadataPacket.Result.*;
import static org.junit.jupiter.api.Assertions.*;

class WorkspaceMetadataUpdateTest {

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
            workspace.commitPageGraph("module", "Old title", "", PageType.STANDARD, "", "", newData);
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
