package com.gtceu.calcboard.client.team;

import com.gtceu.calcboard.api.history.HistoryManager;
import com.gtceu.calcboard.api.history.command.GroupModuleCommand;
import com.gtceu.calcboard.api.model.BoundaryPinNode;
import com.gtceu.calcboard.api.model.CanvasGroupFrame;
import com.gtceu.calcboard.api.model.CanvasStickyNote;
import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.api.model.SubPageModuleUndoRedoBugTest;
import com.gtceu.calcboard.api.model.IngredientStack;
import com.gtceu.calcboard.api.model.ModuleInputPin;
import com.gtceu.calcboard.api.model.ModuleOutputPin;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.solver.FlowGraphModuleHandler;
import com.gtceu.calcboard.api.storage.BlueprintCodec;
import com.gtceu.calcboard.api.storage.BoardManager;
import com.gtceu.calcboard.api.storage.BoardPage;
import com.gtceu.calcboard.api.storage.PageType;
import com.gtceu.calcboard.api.storage.NodeClipboard;
import com.gtceu.calcboard.client.gui.BoardSelectionModel;
import com.gtceu.calcboard.network.packet.s2c.S2CWorkspaceWriteResult;
import net.minecraft.nbt.CompoundTag;
import com.gtceu.calcboard.api.team.TeamWorkspacePage;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public class TeamSubPageModuleIntegrationTest {

    private ClientWorkspaceState state;
    private FlowGraph teamMainGraph;
    private final String mainPageId = "page_team_main";

    @BeforeEach
    public void setUp() {
        BoardManager.getInstance().getPageManager().resetToDefault();
        BoardManager.getInstance().getPageManager().getPages().get(0).setName("Local Personal Factory");

        state = ClientWorkspaceState.getInstance();
        state.clear();
        state.setCurrentMode(ClientWorkspaceState.WorkspaceMode.TEAM);
        state.setCurrentTeamId(UUID.randomUUID());
        state.setCurrentTeamName("Engineering Team");

        TeamWorkspacePage mainTeamPage = new TeamWorkspacePage(mainPageId, "Team Main Factory");
        teamMainGraph = new FlowGraph();
        state.addTeamPage(mainTeamPage, teamMainGraph);
        state.setActiveTeamPageId(mainPageId);
    }

    @AfterEach
    public void tearDown() {
        NodeClipboard.getInstance().copy(null, Set.of());
        state.clear();
        BoardManager.getInstance().getPageManager().resetToDefault();
    }

    @Test
    void deleteNestedModule() {
        checkNestedRemoval(false);
    }

    @Test
    void cutNestedModule() {
        checkNestedRemoval(true);
    }

    private RecipeNode removeNestedModule(boolean cut) {
        var nodes = createTwoConnectedNodes();
        var outer = teamMainGraph.groupIntoModule(Set.of(nodes[1].getId()), "Outer");
        String id = outer.getSubPageId();
        var child = state.getTeamGraph(id);
        var inner = child.groupIntoModule(Set.of(nodes[1].getId()), "Inner");
        finish(inner.getSubPageId(), 1, "");
        finish(id, 1, "");
        state.setActiveTeamPageId(id);
        state.autoCommitAndRelease();
        finish(id, 2, "");
        state.setActiveTeamPageId(mainPageId);
        finish(mainPageId, 1, "");
        SubPageModuleUndoRedoBugTest.removeSelection(teamMainGraph, outer, cut);
        Assertions.assertEquals(3, state.getRemotePages().size());
        state.autoCommitAndRelease();
        return outer;
    }

    @Test
    void changedDescendantKeepsWholeTreeAfterParentSave() {
        var outer = removeNestedModule(true);
        var inner = state.moduleChildren(outer.getSubPageId()).get(0);
        state.getRemotePage(inner).incrementRevision();
        finish(mainPageId, 2, "");
        Assertions.assertEquals(3, state.getRemotePages().size());
    }

    @Test
    void disconnectDiscardsPendingRemoval() {
        removeNestedModule(false);
        var reply = new S2CWorkspaceWriteResult(state.getCurrentTeamId(), mainPageId,
                state.pendingCommitId(mainPageId), 2, "");
        state.clear();
        state.setCurrentTeamId(reply.teamId());
        Assertions.assertFalse(state.finishCommit(reply));
    }

    private void checkNestedRemoval(boolean cut) {
        var outer = removeNestedModule(cut);
        String id = outer.getSubPageId();
        var inner = state.getTeamGraph(id).getNodes().stream().filter(n -> n.isModule()).findFirst().orElseThrow();
        var leaf = state.getTeamGraph(inner.getSubPageId());
        finish(mainPageId, 2, "revision_conflict");
        Assertions.assertEquals(3, state.getRemotePages().size());
        state.autoCommitAndRelease();
        var history = teamMainGraph.getHistoryManager();
        history.undo(teamMainGraph);
        finish(mainPageId, 3, "");
        state.autoCommitAndRelease();
        finish(mainPageId, 4, "");
        Assertions.assertEquals(3, state.getRemotePages().size());
        history.redo(teamMainGraph);
        state.autoCommitAndRelease();
        finish(mainPageId, 5, "");
        Assertions.assertEquals(1, state.getRemotePages().size());
        history.undo(teamMainGraph);
        Assertions.assertSame(outer, teamMainGraph.findNodeById(outer.getId()));
        Assertions.assertSame(inner, state.getTeamGraph(id).findNodeById(inner.getId()));
        Assertions.assertSame(leaf, state.getTeamGraph(inner.getSubPageId()));
    }

    @Test
    void redoCannotRemoveUnseenOrReplacedChild() {
        var nodes = createTwoConnectedNodes();
        var module = teamMainGraph.groupIntoModule(Set.of(nodes[1].getId()), "Child");
        String id = module.getSubPageId();
        finish(id, 2, "");
        finish(mainPageId, 1, "");
        SubPageModuleUndoRedoBugTest.removeSelection(teamMainGraph, module, false);
        state.autoCommitAndRelease();
        finish(mainPageId, 3, "");
        var history = teamMainGraph.getHistoryManager();
        history.undo(teamMainGraph);
        finish(id, 4, "");
        var newer = FlowGraph.deserializeNBT(state.getTeamGraph(id).serializeNBT());
        var extra = RecipeNode.create("Teammate", 20, 10, GTVoltageTier.LV);
        newer.addNode(extra);
        state.getRemotePage(id).incrementRevision();
        var command = history.peekRedo();
        Assertions.assertNull(history.redo(teamMainGraph));
        Assertions.assertSame(command, history.peekRedo());
        state.applyPageData(id, 5, BlueprintCodec.compressTag(newer.serializeNBT()));
        Assertions.assertNull(history.redo(teamMainGraph));
        Assertions.assertSame(command, history.peekRedo());
        Assertions.assertSame(module, teamMainGraph.findNodeById(module.getId()));
        Assertions.assertNotNull(state.getTeamGraph(id).findNodeById(extra.getId()));
    }

    @Test
    void staleChildBlocksCutBeforeChangingTheBoard() {
        var nodes = createTwoConnectedNodes();
        var module = teamMainGraph.groupIntoModule(Set.of(nodes[0].getId(), nodes[1].getId()), "Outer");
        var child = state.getRemotePage(module.getSubPageId());
        child.incrementRevision();
        SubPageModuleUndoRedoBugTest.removeSelection(teamMainGraph, module, true);
        Assertions.assertSame(module, teamMainGraph.findNodeById(module.getId()));
        Assertions.assertSame(child, state.getRemotePage(module.getSubPageId()));
        Assertions.assertFalse(teamMainGraph.getHistoryManager().canUndo());
    }

    @Test
    void historyFollowsTeamGraphAcrossPageWrappers() {
        var nodes = createTwoConnectedNodes();
        var module = teamMainGraph.groupIntoModule(Set.of(nodes[0].getId(), nodes[1].getId()), "Outer");
        SubPageModuleUndoRedoBugTest.removeSelection(teamMainGraph, module, false);
        Assertions.assertFalse(BoardManager.getInstance().getActivePage().getHistoryManager().canUndo());
        state.resolvePage(mainPageId).getHistoryManager().undo(teamMainGraph);
        Assertions.assertNotNull(state.resolvePage(module.getSubPageId()));
        Assertions.assertSame(module, teamMainGraph.findNodeById(module.getId()));
    }

    @Test
    void cutNestedTeamModuleAndPasteTwiceOnPersonalPage() {
        var nodes = createTwoConnectedNodes();
        var outer = teamMainGraph.groupIntoModule(Set.of(nodes[0].getId(), nodes[1].getId()), "Outer");
        var child = state.resolvePage(outer.getSubPageId());
        var inner = child.getGraph().groupIntoModule(Set.of(nodes[0].getId(), nodes[1].getId()), "Inner");
        var selection = new BoardSelectionModel();
        selection.select(outer.getId(), false);
        selection.cutSelection(SubPageModuleUndoRedoBugTest.contextFor(teamMainGraph));
        Assertions.assertEquals(3, state.getRemotePages().size());

        state.setCurrentMode(ClientWorkspaceState.WorkspaceMode.LOCAL);
        var manager = BoardManager.getInstance().getPageManager();
        var root = manager.getActivePage();
        var graph = root.getGraph();
        var screen = SubPageModuleUndoRedoBugTest.contextFor(graph);
        selection.pasteSelection(screen, 100, 100);
        selection.pasteSelection(screen, 200, 200);
        Assertions.assertEquals(5, manager.getPages().size());
        var first = graph.getNodes().get(0);
        var second = graph.getNodes().get(1);
        Assertions.assertNotEquals(outer.getSubPageId(), first.getSubPageId());
        Assertions.assertNotEquals(first.getSubPageId(), second.getSubPageId());
        var firstChild = manager.getPage(first.getSubPageId()).orElseThrow();
        Assertions.assertSame(firstChild.getGraph(), first.getSubGraph());
        var nested = firstChild.getGraph().getNodes().stream().filter(n -> n.isModule()).findFirst().orElseThrow();
        Assertions.assertNotEquals(inner.getId(), nested.getId());
        Assertions.assertNotEquals(inner.getSubPageId(), nested.getSubPageId());
        var machine = nested.getSubGraph().getNodes().stream().filter(n -> n.getName().equals("Distillation Tower")).findFirst().orElseThrow();
        Assertions.assertNotEquals(nodes[0].getId(), machine.getId());
        machine.setName("Edited");
        graph.getHistoryManager().undo(graph);
        Assertions.assertEquals(3, manager.getPages().size());
        Assertions.assertTrue(manager.getPage(second.getSubPageId()).isEmpty());
        graph.getHistoryManager().redo(graph);
        var saved = new CompoundTag();
        manager.serializeNBT(saved);
        manager.deserializeNBT(saved);
        Assertions.assertEquals(5, manager.getPages().size());
        for (var module : manager.getActiveGraph().getNodes()) {
            var page = manager.getPage(module.getSubPageId()).orElseThrow();
            Assertions.assertEquals(root.getId(), page.getParentPageId());
            Assertions.assertEquals(module.getId(), page.getParentModuleNodeId());
            var sub = page.getGraph().getNodes().stream().filter(n -> n.isModule()).findFirst().orElseThrow();
            var leaf = manager.getPage(sub.getSubPageId()).orElseThrow();
            Assertions.assertEquals(page.getId(), leaf.getParentPageId());
            Assertions.assertEquals(sub.getId(), leaf.getParentModuleNodeId());
            String expected = module.getId().equals(first.getId()) ? "Edited" : "Distillation Tower";
            Assertions.assertTrue(leaf.getGraph().getNodes().stream().anyMatch(n -> n.getName().equals(expected)));
            Assertions.assertFalse(leaf.getGraph().getConnections().isEmpty());
            for (var edge : leaf.getGraph().getConnections()) {
                Assertions.assertNotNull(leaf.getGraph().findNodeById(edge.fromNodeId()));
                Assertions.assertNotNull(leaf.getGraph().findNodeById(edge.toNodeId()));
            }
        }
    }

    @Test
    void pasteOnAnotherTeamPageSurvivesDeletingOriginal() {
        var nodes = createTwoConnectedNodes();
        var module = teamMainGraph.groupIntoModule(Set.of(nodes[0].getId(), nodes[1].getId()), "Module");
        var selection = new BoardSelectionModel();
        selection.select(module.getId(), false);
        var source = SubPageModuleUndoRedoBugTest.contextFor(teamMainGraph);
        selection.copySelection(source);
        state.getTeamGraph(module.getSubPageId()).findNodeById(nodes[0].getId()).setName("Changed after copy");
        var target = new FlowGraph();
        state.addTeamPage(new TeamWorkspacePage("target", "Target"), target);
        selection.pasteSelection(SubPageModuleUndoRedoBugTest.contextFor(target), 100, 100);
        var pasted = target.getNodes().get(0);
        SubPageModuleUndoRedoBugTest.removeSelection(teamMainGraph, module, false);
        var page = state.resolvePage(pasted.getSubPageId());
        Assertions.assertNotNull(page);
        Assertions.assertEquals("target", page.getParentPageId());
        Assertions.assertEquals(pasted.getId(), page.getParentModuleNodeId());
        Assertions.assertTrue(page.getGraph().getNodes().stream().anyMatch(n -> n.getName().equals("Distillation Tower")));
        finish(page.getId(), 2, "");
        finish("target", 1, "");
        state.setActiveTeamPageId("target");
        target.getHistoryManager().undo(target);
        Assertions.assertNotNull(state.getRemotePage(page.getId()));
        state.autoCommitAndRelease();
        finish("target", 2, "");
        Assertions.assertNull(state.getRemotePage(page.getId()));
        target.getHistoryManager().redo(target);
        Assertions.assertSame(page.getGraph(), state.getTeamGraph(page.getId()));
        finish(page.getId(), 3, "");
        state.getRemotePage(page.getId()).incrementRevision();
        Assertions.assertNull(target.getHistoryManager().undo(target));
        Assertions.assertSame(pasted, target.findNodeById(pasted.getId()));
        Assertions.assertEquals(1, BoardManager.getInstance().getPages().size());
    }

    @Test
    void missingModulePageBlocksCutAndKeepsClipboard() {
        var nodes = createTwoConnectedNodes();
        NodeClipboard.getInstance().copy(teamMainGraph, Set.of(nodes[0].getId()));
        var module = teamMainGraph.groupIntoModule(Set.of(nodes[0].getId(), nodes[1].getId()), "Missing");
        state.removeTeamPage(module.getSubPageId());
        var selection = new BoardSelectionModel();
        selection.select(module.getId(), false);
        selection.cutSelection(SubPageModuleUndoRedoBugTest.contextFor(teamMainGraph));
        Assertions.assertSame(module, teamMainGraph.findNodeById(module.getId()));
        Assertions.assertFalse(teamMainGraph.getHistoryManager().canUndo());
        var result = NodeClipboard.getInstance().paste(teamMainGraph, 0, 0);
        Assertions.assertEquals("Distillation Tower", result.nodes().get(0).getName());
    }

    @Test
    void duplicateAndExpandKeepsMachinesAndPortOriginsDistinct() {
        var nodes = createTwoConnectedNodes();
        var original = teamMainGraph.groupIntoModule(Set.of(nodes[1].getId()), "Cracking");
        var selection = new BoardSelectionModel();
        selection.select(original.getId(), false);
        selection.duplicateSelection(SubPageModuleUndoRedoBugTest.contextFor(teamMainGraph), 300, 100);
        var duplicate = teamMainGraph.getNodes().get(teamMainGraph.getNodes().size() - 1);
        Assertions.assertNotEquals(original.getSubPageId(), duplicate.getSubPageId());
        var graph = state.getTeamGraph(duplicate.getSubPageId());
        Assertions.assertFalse(duplicate.getInputPinNodeIds().isEmpty());
        for (String id : duplicate.getInputPinNodeIds()) {
            Assertions.assertInstanceOf(BoundaryPinNode.class, graph.findNodeById(id));
        }
        var origin = duplicate.getModuleInputOrigins().get(0).get(0);
        Assertions.assertNotNull(graph.findNodeById(origin.internalNodeId()));
        Assertions.assertTrue(teamMainGraph.expandModule(duplicate));
        Assertions.assertTrue(teamMainGraph.expandModule(original));
        Assertions.assertEquals(3, teamMainGraph.getNodes().stream().map(n -> n.getId()).distinct().count());
        var expanded = teamMainGraph.findNodeById(nodes[1].getId());
        Assertions.assertNotNull(expanded);
        Assertions.assertNotSame(nodes[1], expanded);
        Assertions.assertSame(nodes[1], state.getTeamGraph(original.getSubPageId()).findNodeById(nodes[1].getId()));
    }

    @Test
    void personalModulePastedIntoTeamKeepsCompoundMembership() {
        state.setCurrentMode(ClientWorkspaceState.WorkspaceMode.LOCAL);
        var local = BoardManager.getInstance().getActiveGraph();
        var top = RecipeNode.create("Top", 20, 10, GTVoltageTier.LV);
        var bottom = RecipeNode.create("Bottom", 20, 10, GTVoltageTier.LV);
        local.addNode(top);
        local.addNode(bottom);
        var module = local.groupIntoModule(Set.of(top.getId(), bottom.getId()), "Layers");
        var child = module.getSubGraph();
        top.setCompoundMetadata("layers", 0, 2, top.getId());
        bottom.setCompoundMetadata("layers", 1, 2, top.getId());
        var frame = new CanvasGroupFrame("frame", "Layers", 0, 0, 0, 300, 300);
        frame.setCompoundFrame(true);
        frame.setCompoundGroupId("layers");
        frame.addNode(top.getId());
        frame.addNode(bottom.getId());
        child.addFrame(frame);
        child.addStickyNote(new CanvasStickyNote("note", "Title", "Reminder", 0, 0, 0, 100, 100));
        NodeClipboard.getInstance().copy(local, Set.of(module.getId()));
        state.setCurrentMode(ClientWorkspaceState.WorkspaceMode.TEAM);
        var result = NodeClipboard.getInstance().paste(teamMainGraph, 0, 0);
        var copy = state.getTeamGraph(result.nodes().get(0).getSubPageId());
        var copiedFrame = copy.getFrames().get(0);
        Assertions.assertNotEquals("frame", copiedFrame.getId());
        Assertions.assertNotEquals("layers", copiedFrame.getCompoundGroupId());
        Assertions.assertEquals(2, copiedFrame.getContainedNodeIds().size());
        for (String id : copiedFrame.getContainedNodeIds()) {
            var layer = copy.findNodeById(id);
            Assertions.assertEquals(copiedFrame.getCompoundGroupId(), layer.getCompoundGroupId());
            Assertions.assertEquals("Top", copy.findNodeById(layer.getCompoundMasterNodeId()).getName());
        }
        Assertions.assertNotEquals("note", copy.getStickyNotes().get(0).getId());
        Assertions.assertEquals("Reminder", copy.getStickyNotes().get(0).getContent());
    }

    @Test
    void cyclicModuleReferenceStopsCut() {
        var nodes = createTwoConnectedNodes();
        var module = teamMainGraph.groupIntoModule(Set.of(nodes[0].getId(), nodes[1].getId()), "Cycle");
        var loop = RecipeNode.create("Loop", 20, 10, GTVoltageTier.LV);
        loop.setModule(true);
        loop.setSubPageId(module.getSubPageId());
        module.getSubGraph().addNode(loop);
        SubPageModuleUndoRedoBugTest.removeSelection(teamMainGraph, module, true);
        Assertions.assertSame(module, teamMainGraph.findNodeById(module.getId()));
        Assertions.assertEquals(2, state.getRemotePages().size());
        Assertions.assertFalse(teamMainGraph.getHistoryManager().canUndo());
    }

    private RecipeNode[] createTwoConnectedNodes() {
        RecipeNode n1 = RecipeNode.create("Distillation Tower", 200, 30, GTVoltageTier.EV);
        n1.setPos(150, 150);
        IngredientStack oil = IngredientStack.fluid(ResourceLocation.tryParse("gtceu:oil"), "Crude Oil", 1000);
        IngredientStack nap = IngredientStack.fluid(ResourceLocation.tryParse("gtceu:naphtha"), "Naphtha", 500);
        n1.getInputs().add(oil);
        n1.getOutputs().add(nap);

        RecipeNode n2 = RecipeNode.create("Cracking Unit", 150, 25, GTVoltageTier.EV);
        n2.setPos(350, 150);
        IngredientStack eth = IngredientStack.fluid(ResourceLocation.tryParse("gtceu:ethylene"), "Ethylene", 400);
        n2.getInputs().add(nap);
        n2.getOutputs().add(eth);

        teamMainGraph.addNode(n1);
        teamMainGraph.addNode(n2);
        teamMainGraph.addConnection(n1.getId(), 0, n2.getId(), 0);

        return new RecipeNode[]{n1, n2};
    }

    @Test
    public void testGroupIntoModuleInTeamModeAddsSubPageToTeamWorkspaceAndKeepsLocalClean() {
        RecipeNode[] nodes = createTwoConnectedNodes();
        int initialLocalPageCount = BoardManager.getInstance().getPages().size();
        Assertions.assertEquals(1, initialLocalPageCount);

        RecipeNode moduleNode = FlowGraphModuleHandler.groupIntoModule(
                teamMainGraph,
                Set.of(nodes[0].getId(), nodes[1].getId()),
                "Hydrocarbon Processing"
        );

        Assertions.assertNotNull(moduleNode);
        Assertions.assertTrue(moduleNode.isModule());

        String subPageId = moduleNode.getSubPageId();
        Assertions.assertNotNull(subPageId);
        Assertions.assertFalse(subPageId.isEmpty());

        Assertions.assertEquals(initialLocalPageCount, BoardManager.getInstance().getPages().size());
        Assertions.assertTrue(BoardManager.getInstance().getPage(subPageId).isEmpty());

        TeamWorkspacePage teamSubPage = state.getRemotePage(subPageId);
        Assertions.assertNotNull(teamSubPage);
        Assertions.assertEquals(PageType.MODULE, teamSubPage.getPageType());
        Assertions.assertEquals(mainPageId, teamSubPage.getParentPageId());
        Assertions.assertEquals(moduleNode.getId(), teamSubPage.getParentModuleNodeId());
        Assertions.assertEquals("Hydrocarbon Processing", teamSubPage.getTitle());

        BoardPage subBoardPage = state.getTeamPageAsBoardPage(subPageId);
        Assertions.assertNotNull(subBoardPage);
        Assertions.assertTrue(subBoardPage.isModuleSubPage());
        Assertions.assertEquals(mainPageId, subBoardPage.getParentPageId());
        Assertions.assertEquals(moduleNode.getId(), subBoardPage.getParentModuleNodeId());

        FlowGraph subGraph = state.getTeamGraph(subPageId);
        Assertions.assertNotNull(subGraph);
        Assertions.assertEquals(2, moduleNode.getContainedMachineCount());

        boolean hasInPin = subGraph.getNodes().stream().anyMatch(n -> n instanceof ModuleInputPin);
        boolean hasOutPin = subGraph.getNodes().stream().anyMatch(n -> n instanceof ModuleOutputPin);
        Assertions.assertTrue(hasInPin);
        Assertions.assertTrue(hasOutPin);
    }

    @Test
    public void testExpandModuleInTeamModeRemovesSubPageFromTeamWorkspace() {
        RecipeNode[] nodes = createTwoConnectedNodes();
        RecipeNode moduleNode = FlowGraphModuleHandler.groupIntoModule(
                teamMainGraph,
                Set.of(nodes[0].getId(), nodes[1].getId()),
                "Hydrocarbon Processing"
        );
        Assertions.assertNotNull(moduleNode);
        String subPageId = moduleNode.getSubPageId();
        Assertions.assertNotNull(state.getRemotePage(subPageId));

        finish(subPageId, 1, "");
        finish(mainPageId, 1, "");
        boolean expanded = FlowGraphModuleHandler.expandModule(teamMainGraph, moduleNode);
        Assertions.assertTrue(expanded);
        Assertions.assertNotNull(state.getRemotePage(subPageId));
        state.autoCommitAndRelease();
        finish(mainPageId, 2, "");

        Assertions.assertNull(state.getRemotePage(subPageId));
        Assertions.assertNull(state.getTeamPageAsBoardPage(subPageId));
        Assertions.assertEquals(1, BoardManager.getInstance().getPages().size());

        boolean hasBoundaryPins = teamMainGraph.getNodes().stream().anyMatch(n -> n instanceof BoundaryPinNode);
        Assertions.assertFalse(hasBoundaryPins);
        Assertions.assertTrue(teamMainGraph.getNodes().stream().anyMatch(n -> n.getId().equals(nodes[0].getId())));
        Assertions.assertTrue(teamMainGraph.getNodes().stream().anyMatch(n -> n.getId().equals(nodes[1].getId())));
    }

    @Test
    public void testUndoRedoGroupModuleInTeamMode() {
        RecipeNode[] nodes = createTwoConnectedNodes();
        HistoryManager historyManager = new HistoryManager();

        List<RecipeNode> origNodes = new ArrayList<>(teamMainGraph.getNodes());
        List<FlowGraph.ConnectionEdge> origEdges = new ArrayList<>(teamMainGraph.getConnections());

        RecipeNode moduleNode = FlowGraphModuleHandler.groupIntoModule(
                teamMainGraph,
                Set.of(nodes[0].getId(), nodes[1].getId()),
                "Hydrocarbon Module"
        );
        Assertions.assertNotNull(moduleNode);
        String subPageId = moduleNode.getSubPageId();

        List<RecipeNode> groupedNodes = new ArrayList<>();
        for (RecipeNode n : origNodes) {
            if (!teamMainGraph.getNodes().contains(n)) {
                groupedNodes.add(n);
            }
        }
        List<FlowGraph.ConnectionEdge> rewires = new ArrayList<>(teamMainGraph.getConnections());

        BoardPage capturedSubPage = state.getTeamPageAsBoardPage(subPageId);
        historyManager.record(new GroupModuleCommand(
                groupedNodes, moduleNode, origEdges, rewires,
                Collections.emptyList(), Collections.emptyList(), capturedSubPage
        ));

        Assertions.assertNotNull(state.getRemotePage(subPageId));
        Assertions.assertEquals(1, BoardManager.getInstance().getPages().size());

        finish(subPageId, 1, "");
        finish(mainPageId, 1, "");
        historyManager.undo(teamMainGraph);
        Assertions.assertNotNull(state.getRemotePage(subPageId));
        state.autoCommitAndRelease();
        finish(mainPageId, 2, "");
        Assertions.assertNull(state.getRemotePage(subPageId));
        Assertions.assertEquals(1, BoardManager.getInstance().getPages().size());
        Assertions.assertTrue(teamMainGraph.getNodes().contains(nodes[0]));
        Assertions.assertTrue(teamMainGraph.getNodes().contains(nodes[1]));

        historyManager.redo(teamMainGraph);

        Assertions.assertNotNull(state.getRemotePage(subPageId));
        Assertions.assertEquals(PageType.MODULE, state.getRemotePage(subPageId).getPageType());
        Assertions.assertEquals(1, BoardManager.getInstance().getPages().size());
        Assertions.assertTrue(teamMainGraph.getNodes().contains(moduleNode));
        finish(subPageId, 3, "");
        state.getRemotePage(subPageId).incrementRevision();
        Assertions.assertNull(historyManager.undo(teamMainGraph));
        Assertions.assertTrue(teamMainGraph.getNodes().contains(moduleNode));
    }

    private void finish(String id, int revision, @javax.annotation.Nonnull String error) {
        var request = state.pendingCommitId(id);
        Assertions.assertNotNull(request);
        Assertions.assertTrue(state.finishCommit(new S2CWorkspaceWriteResult(
                state.getCurrentTeamId(), id, request, revision, error)));
    }

    private boolean expand(RecipeNode module) {
        var screen = SubPageModuleUndoRedoBugTest.contextFor(teamMainGraph);
        return FlowGraphModuleHandler.expandModule(teamMainGraph, module, screen::recordCommand);
    }

    @Test
    void staleExpansionWaitsForCurrentChildAndRejectionKeepsItRecoverable() {
        var nodes = createTwoConnectedNodes();
        var module = teamMainGraph.groupIntoModule(Set.of(nodes[1].getId()), "Outer");
        String id = module.getSubPageId();
        finish(id, 1, "");
        finish(mainPageId, 1, "");
        var latest = FlowGraph.deserializeNBT(module.getSubGraph().serializeNBT());
        var added = RecipeNode.create("New machine", 20, 10, GTVoltageTier.LV);
        latest.addNode(added);
        state.getRemotePage(id).incrementRevision();
        Assertions.assertFalse(expand(module));
        Assertions.assertTrue(state.isPageLoading(id));
        Assertions.assertSame(module, teamMainGraph.findNodeById(module.getId()));
        Assertions.assertFalse(teamMainGraph.getHistoryManager().canUndo());

        state.applyPageData(id, 2, BlueprintCodec.compressTag(latest.serializeNBT()));
        var before = state.getTeamGraph(id).serializeNBT();
        Assertions.assertTrue(expand(module));
        Assertions.assertNotNull(teamMainGraph.findNodeById(added.getId()));
        state.autoCommitAndRelease();
        finish(mainPageId, 2, "conflict");
        Assertions.assertTrue(state.isPageDirty(mainPageId));
        Assertions.assertEquals(before, state.resolvePage(id).getGraph().serializeNBT());
        teamMainGraph.getHistoryManager().undo(teamMainGraph);
        Assertions.assertNotNull(module.getSubGraph().findNodeById(added.getId()));
        Assertions.assertNull(teamMainGraph.findNodeById(added.getId()));
    }

    @Test
    void undoRedoExpansionRestoresNestedPageAndKeepsPinsOffParent() {
        var nodes = createTwoConnectedNodes();
        var module = teamMainGraph.groupIntoModule(Set.of(nodes[1].getId()), "Outer");
        String id = module.getSubPageId();
        var child = state.getTeamGraph(id);
        var inner = child.groupIntoModule(Set.of(nodes[1].getId()), "Inner");
        finish(mainPageId, 1, "");
        finish(id, 1, "");
        state.setActiveTeamPageId(id);
        state.autoCommitAndRelease();
        finish(id, 2, "");
        state.setActiveTeamPageId(mainPageId);
        Assertions.assertTrue(expand(module));
        state.autoCommitAndRelease();
        finish(mainPageId, 2, "");
        Assertions.assertNull(state.getRemotePage(id));
        Assertions.assertEquals(mainPageId, state.resolvePage(inner.getSubPageId()).getParentPageId());

        var history = teamMainGraph.getHistoryManager();
        history.undo(teamMainGraph);
        var reopened = state.resolvePage(id);
        Assertions.assertSame(inner, reopened.getGraph().findNodeById(inner.getId()));
        Assertions.assertEquals(id, state.resolvePage(inner.getSubPageId()).getParentPageId());
        Assertions.assertTrue(reopened.getGraph().getNodes().stream().anyMatch(n -> n.isBoundaryPin()));
        Assertions.assertEquals(1, BoardManager.getInstance().getPages().size());
        finish(id, 3, "");
        history.redo(teamMainGraph);
        Assertions.assertFalse(teamMainGraph.getNodes().stream().anyMatch(n -> n.isBoundaryPin()));
        Assertions.assertNotNull(teamMainGraph.findNodeById(inner.getId()));
        Assertions.assertTrue(teamMainGraph.getConnections().stream().anyMatch(e ->
                e.fromNodeId().equals(nodes[0].getId()) && e.toNodeId().equals(inner.getId())));
        state.autoCommitAndRelease();
        finish(mainPageId, 3, "");
        Assertions.assertNull(state.getRemotePage(id));
        history.undo(teamMainGraph);
        finish(id, 4, "");
        state.getRemotePage(id).incrementRevision();
        Assertions.assertNull(history.redo(teamMainGraph));
        Assertions.assertSame(module, teamMainGraph.findNodeById(module.getId()));
    }

    @Test
    void newerChildSurvivesDelayedParentAcknowledgement() {
        var nodes = createTwoConnectedNodes();
        var module = teamMainGraph.groupIntoModule(Set.of(nodes[1].getId()), "Outer");
        String id = module.getSubPageId();
        finish(id, 1, "");
        finish(mainPageId, 1, "");
        Assertions.assertTrue(expand(module));
        state.autoCommitAndRelease();
        var newer = new FlowGraph();
        var added = RecipeNode.create("Another player's edit", 20, 10, GTVoltageTier.LV);
        newer.addNode(added);
        state.applyPageData(id, 2, BlueprintCodec.compressTag(newer.serializeNBT()));
        finish(mainPageId, 2, "");
        Assertions.assertNotNull(state.resolvePage(id).getGraph().findNodeById(added.getId()));
    }

    @Test
    void standaloneExpansionNeedsNoRegisteredPage() {
        var nodes = createTwoConnectedNodes();
        var module = FlowGraphModuleHandler.compressToVirtualModule(teamMainGraph, Set.of(nodes[1].getId()), "Virtual");
        Assertions.assertTrue(expand(module));
        teamMainGraph.getHistoryManager().undo(teamMainGraph);
        Assertions.assertSame(module, teamMainGraph.findNodeById(module.getId()));
        Assertions.assertEquals(1, state.getRemotePages().size());
    }

    @Test
    public void testResolveActiveWorkspacePageHierarchyInTeamMode() {
        RecipeNode[] nodes = createTwoConnectedNodes();
        RecipeNode moduleNode = FlowGraphModuleHandler.groupIntoModule(
                teamMainGraph,
                Set.of(nodes[0].getId(), nodes[1].getId()),
                "Hydrocarbon Hierarchy"
        );
        Assertions.assertNotNull(moduleNode);
        String subPageId = moduleNode.getSubPageId();

        BoardPage resolvedSubPage = ClientWorkspaceState.resolveActiveWorkspacePage(subPageId);
        Assertions.assertNotNull(resolvedSubPage);
        Assertions.assertTrue(resolvedSubPage.isModuleSubPage());
        Assertions.assertEquals(mainPageId, resolvedSubPage.getParentPageId());
        Assertions.assertEquals(moduleNode.getId(), resolvedSubPage.getParentModuleNodeId());

        BoardPage resolvedParent = ClientWorkspaceState.resolveActiveWorkspacePage(resolvedSubPage.getParentPageId());
        Assertions.assertNotNull(resolvedParent);
        Assertions.assertEquals(mainPageId, resolvedParent.getId());
        Assertions.assertEquals("Team Main Factory", resolvedParent.getName());
    }
}
