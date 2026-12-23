package com.gtceu.calcboard.client.team;

import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.storage.BlueprintCodec;
import com.gtceu.calcboard.api.team.CommitLogEntry;
import com.gtceu.calcboard.api.team.TeamWorkspacePage;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import com.gtceu.calcboard.network.packet.s2c.ClientPacketHandler;
import com.gtceu.calcboard.network.packet.s2c.S2CBroadcastPresencePacket;
import com.gtceu.calcboard.network.packet.s2c.S2CChunkedDataPacket;
import com.gtceu.calcboard.network.packet.s2c.S2CLockResultPacket;
import com.gtceu.calcboard.network.packet.s2c.S2CSyncCommitHistoryPacket;
import com.gtceu.calcboard.network.packet.s2c.S2CSyncPageDataPacket;
import com.gtceu.calcboard.server.storage.TeamWorkspaceData;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WorkspaceGraphRecoveryTest {
    private static final String ID = "page_main";
    private final ClientWorkspaceState client = ClientWorkspaceState.getInstance();
    private final FlowGraph original = new FlowGraph();
    private byte[] bytes;
    private final int previousRevision = client.getGlobalRevision();

    @BeforeEach
    void loadPage() {
        client.clear();
        client.setCurrentTeamId(UUID.randomUUID());
        client.setCurrentMode(ClientWorkspaceState.WorkspaceMode.TEAM);
        original.addNode(RecipeNode.create("Machine", 0, 0, GTVoltageTier.LV));
        bytes = BlueprintCodec.compressTag(original.serializeNBT());
        client.updateRemotePages(List.of(new TeamWorkspacePage(ID, "Main", 1, bytes)));
    }

    @AfterEach
    void reset() {
        client.clear();
        client.setGlobalRevision(previousRevision);
    }

    @Test
    void samePageAndRevisionInAnotherTeamRequireFreshData() {
        UUID first = client.getCurrentTeamId();
        TeamWorkspaceData second = new TeamWorkspaceData(UUID.randomUUID(), "Second");
        client.setPageViewport(ID, 20, 30, 2);
        client.setLockHeld(ID, true);
        assertTrue(client.isPageLoaded(ID));
        assertEquals(1, client.getTeamGraph(ID).getNodes().size());
        UUID transfer = UUID.randomUUID();
        ClientPacketHandler.handleChunkedData(new S2CChunkedDataPacket(first, transfer, ID, 1, 0, 2, bytes));
        client.updateWorkspaceMeta(second.buildMetaPacket());

        assertTrue(client.isPageLoading(ID));
        assertFalse(client.isPageLoaded(ID));
        assertFalse(client.doesHoldLock(ID));
        assertNull(client.getPageViewport(ID));
        assertTrue(client.getTeamGraph(ID).getNodes().isEmpty());
        ClientPacketHandler.handleSyncPageData(new S2CSyncPageDataPacket(first, ID, 1, bytes));
        ClientPacketHandler.handleChunkedData(new S2CChunkedDataPacket(first, transfer, ID, 1, 1, 2, new byte[0]));
        assertTrue(client.isPageLoading(ID));
        UUID current = client.getCurrentTeamId();
        assertEquals(second.getTeamId(), current);
        ClientPacketHandler.handleChunkedData(new S2CChunkedDataPacket(current, transfer, ID, 1, 1, 2, new byte[0]));
        assertTrue(client.isPageLoading(ID));
        ClientPacketHandler.handleChunkedData(new S2CChunkedDataPacket(current, transfer, ID, 1, 0, 2, new byte[0]));
        assertTrue(client.isPageLoaded(ID));
        ClientPacketHandler.handleSyncPageData(new S2CSyncPageDataPacket(first, ID, 2, bytes));
        assertTrue(client.getTeamGraph(ID).getNodes().isEmpty());
        assertEquals(1, client.getRemotePage(ID).getPageRevision());
    }

    @Test
    void staleLockPresenceAndHistoryCannotRepopulateClearedState() {
        UUID first = client.getCurrentTeamId();
        var member = new S2CBroadcastPresencePacket.MemberPresence(UUID.randomUUID(), "Alice", ID, true);
        var presence = new S2CBroadcastPresencePacket(first, List.of(member));
        ClientPacketHandler.handlePresence(presence);
        assertEquals(List.of(member), client.getActivePresence());
        var second = new TeamWorkspaceData(UUID.randomUUID(), "Second");
        ClientPacketHandler.handleSyncWorkspaceMeta(second.buildMetaPacket());
        assertTrue(client.getActivePresence().isEmpty());
        ClientPacketHandler.handlePresence(presence);
        ClientPacketHandler.handleLockResult(new S2CLockResultPacket(first, ID, true, member.getPlayerUUID(), "Alice", Long.MAX_VALUE));
        var entry = new CommitLogEntry(1, member.getPlayerUUID(), "Alice", 1L, ID, "Saved", 1, 0, 0);
        ClientPacketHandler.handleSyncCommitHistory(new S2CSyncCommitHistoryPacket(first, 1, List.of(entry)));
        assertTrue(client.getActivePresence().isEmpty());
        assertNull(client.getRemotePage(ID).getLockHolderUUID());
        assertTrue(client.getCommitHistory().isEmpty());
    }

    @Test
    void draftIsOnlyAvailableWhenReturningToItsTeam() {
        UUID first = client.getCurrentTeamId();
        FlowGraph draft = client.getTeamGraph(ID);
        client.markPageDirty(ID);
        client.autoCommitAndRelease();
        assertNotNull(client.pendingCommitId(ID));
        client.updateWorkspaceMeta(new TeamWorkspaceData(UUID.randomUUID(), "Second").buildMetaPacket());
        assertFalse(client.isPageDirty(ID));
        assertNotSame(draft, client.getTeamGraph(ID));
        client.updateWorkspaceMeta(new TeamWorkspaceData(first, "First").buildMetaPacket());
        assertTrue(client.isPageDirty(ID));
        assertSame(draft, client.getTeamGraph(ID));
        assertNull(client.pendingCommitId(ID));
    }

    @Test
    void truncatedTrailerKeepsLastGraphAndAllowsRetryAtSameRevision() {
        FlowGraph before = client.getTeamGraph(ID);
        client.applyPageData(ID, 2, Arrays.copyOf(bytes, bytes.length - 1));
        assertSame(before, client.getTeamGraph(ID));
        assertEquals(1, client.getRemotePage(ID).getPageRevision());
        assertArrayEquals(bytes, client.getRemotePage(ID).getCompressedGraphData());
        assertFalse(client.isPageLoaded(ID));
        client.markPageDirty(ID);
        assertFalse(client.isPageDirty(ID));
        client.requestPageDataIfNeeded(ID);
        assertTrue(client.isPageLoading(ID));
        client.applyPageData(ID, 2, BlueprintCodec.compressTag(new FlowGraph().serializeNBT()));
        assertTrue(client.isPageLoaded(ID));
        assertEquals(2, client.getRemotePage(ID).getPageRevision());
        assertTrue(client.getTeamGraph(ID).getNodes().isEmpty());
    }

    @Test
    void fullSyncFailurePreservesGraphUntilDeliberateEmptyPageArrives() {
        FlowGraph before = client.getTeamGraph(ID);
        client.updateRemotePages(List.of(new TeamWorkspacePage(ID, "Main", 2, new byte[]{1, 2})));
        assertSame(before, client.getTeamGraph(ID));
        assertFalse(client.isPageLoaded(ID));
        client.applyPageData(ID, 2, new byte[0]);
        assertTrue(client.isPageLoaded(ID));
        assertTrue(client.getTeamGraph(ID).getNodes().isEmpty());
    }

    @Test
    void nonGraphTagCannotReplacePage() {
        client.applyPageData(ID, 2, BlueprintCodec.compressTag(new CompoundTag()));
        assertFalse(client.isPageLoaded(ID));
        assertEquals(1, client.getTeamGraph(ID).getNodes().size());
    }

    @Test
    void serializationFailureLeavesDraftUnsent() {
        FlowGraph broken = new FlowGraph() {
            @Override public CompoundTag serializeNBT() {
                throw new IllegalStateException("Cannot serialize");
            }
        };
        client.addTeamPage(new TeamWorkspacePage("new", "New"), broken);
        assertTrue(client.isPageDirty("new"));
        assertNull(client.pendingCommitId("new"));
        assertSame(broken, client.getTeamGraph("new"));
    }

    @Test
    void metadataBeforeCorruptPayloadKeepsTheLastGraphReadOnly() {
        FlowGraph before = client.getTeamGraph(ID);
        TeamWorkspaceData server = new TeamWorkspaceData(client.getCurrentTeamId(), "Team");
        server.addOrUpdatePage(new TeamWorkspacePage(ID, "Main", 2, bytes));
        client.updateWorkspaceMeta(server.buildMetaPacket());
        client.applyPageData(ID, 2, Arrays.copyOf(bytes, bytes.length / 2));
        assertSame(before, client.getTeamGraph(ID));
        assertTrue(client.hasPageLoadFailed(ID));
        assertFalse(client.isPageLoading(ID));
        assertFalse(client.isPageLoaded(ID));
        client.applyPageData(ID, 1, new byte[0]);
        assertTrue(client.hasPageLoadFailed(ID));
        client.applyPageData(ID, 2, bytes);
        assertFalse(client.hasPageLoadFailed(ID));
        assertTrue(client.isPageLoaded(ID));
        assertEquals(1, client.getTeamGraph(ID).getNodes().size());
    }

    @Test
    void failedFirstDecodeCannotSubmitPlaceholderGraph() {
        client.addTeamPage(new TeamWorkspacePage("broken", "Broken", 1, new byte[]{1}), null);
        assertTrue(client.hasPageLoadFailed("broken"));
        assertFalse(client.isPageLoaded("broken"));
        assertFalse(client.isPageDirty("broken"));
        assertNull(client.pendingCommitId("broken"));
        client.applyPageData("broken", 1, bytes);
        assertTrue(client.isPageLoaded("broken"));
    }

    @Test
    void fullSyncCannotBlockADirtyDraftWithCorruptData() {
        client.markPageDirty(ID);
        client.updateRemotePages(List.of(new TeamWorkspacePage(ID, "Main", 2, new byte[]{1})));
        assertFalse(client.hasPageLoadFailed(ID));
        assertTrue(client.isPageDirty(ID));
        assertEquals(1, client.getTeamGraph(ID).getNodes().size());
    }
}
