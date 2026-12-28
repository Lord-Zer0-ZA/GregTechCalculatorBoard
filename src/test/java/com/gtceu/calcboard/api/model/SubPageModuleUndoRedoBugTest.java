package com.gtceu.calcboard.api.model;

import com.gtceu.calcboard.api.history.BoardCommand;
import com.gtceu.calcboard.api.history.HistoryManager;
import com.gtceu.calcboard.api.storage.BoardManager;
import com.gtceu.calcboard.api.storage.BoardPage;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import com.gtceu.calcboard.api.storage.WorkspacePageRegistry;
import com.gtceu.calcboard.client.gui.BoardSelectionModel;
import com.gtceu.calcboard.client.gui.api.IBoardScreenContext;
import java.lang.reflect.Proxy;
import java.util.function.IntSupplier;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class SubPageModuleUndoRedoBugTest {

    @BeforeEach
    public void setup() {
        BoardManager.getInstance().getPageManager().resetToDefault();
        BoardManager.getInstance().getPageManager().getPages().get(0).setName("Main Factory");
    }

    @Test
    void expandingOuterPageKeepsNestedPageRegisteredThroughUndoAndRedo() {
        var root = BoardManager.getInstance().getActivePage();
        var graph = root.getGraph();
        var workspace = WorkspacePageRegistry.getHandler(graph);
        var machine = RecipeNode.create("Reactor", 100, 20, GTVoltageTier.MV);
        graph.addNode(machine);
        var outer = graph.groupIntoModule(Set.of(machine.getId()), "Outer");
        var child = workspace.resolvePage(outer.getSubPageId());
        var inner = child.getGraph().groupIntoModule(Set.of(machine.getId()), "Inner");
        var history = graph.getHistoryManager();
        Assertions.assertTrue(com.gtceu.calcboard.api.solver.FlowGraphModuleHandler.expandModule(graph, outer, history::record));
        Assertions.assertEquals(root.getId(), workspace.resolvePage(inner.getSubPageId()).getParentPageId());
        history.undo(graph);
        Assertions.assertEquals(child.getId(), workspace.resolvePage(inner.getSubPageId()).getParentPageId());
        history.redo(graph);
        var nested = workspace.resolvePage(inner.getSubPageId());
        Assertions.assertEquals(root.getId(), nested.getParentPageId());
        Assertions.assertNotNull(nested.getGraph().findNodeById(machine.getId()));
    }

    @Test
    void deleteNestedModule() {
        checkRemoval(BoardManager.getInstance().getActivePage(), false, () -> BoardManager.getInstance().getPages().size());
    }

    @Test
    void cutNestedModule() {
        checkRemoval(BoardManager.getInstance().getActivePage(), true, () -> BoardManager.getInstance().getPages().size());
    }

    public static void checkRemoval(BoardPage root, boolean cut, IntSupplier count) {
        var graph = root.getGraph();
        var handler = WorkspacePageRegistry.getHandler(graph);
        var machine = RecipeNode.create("Reactor", 100, 20, GTVoltageTier.MV);
        graph.addNode(machine);
        var outer = graph.groupIntoModule(Set.of(machine.getId()), "Outer");
        var child = handler.resolvePage(outer.getSubPageId());
        var inner = child.getGraph().groupIntoModule(Set.of(machine.getId()), "Inner");
        var history = root.getHistoryManager();
        removeSelection(graph, outer, cut);
        for (int i = 0; i < 2; i++) {
            if (i > 0) history.redo(graph);
            Assertions.assertEquals(1, count.getAsInt());
            Assertions.assertTrue(graph.getNodes().isEmpty());
            history.undo(graph);
            Assertions.assertEquals(3, count.getAsInt());
            Assertions.assertSame(outer, graph.findNodeById(outer.getId()));
            var restored = handler.resolvePage(outer.getSubPageId());
            Assertions.assertEquals(root.getId(), restored.getParentPageId());
            Assertions.assertEquals(outer.getId(), restored.getParentModuleNodeId());
            Assertions.assertSame(inner, restored.getGraph().findNodeById(inner.getId()));
            var nested = handler.resolvePage(inner.getSubPageId());
            Assertions.assertEquals(child.getId(), nested.getParentPageId());
            Assertions.assertEquals(inner.getId(), nested.getParentModuleNodeId());
            Assertions.assertNotNull(nested.getGraph().findNodeById(machine.getId()));
        }
    }

    public static void removeSelection(FlowGraph graph, RecipeNode outer, boolean cut) {
        var context = contextFor(graph);
        var selection = new BoardSelectionModel();
        selection.select(outer.getId(), false);
        if (cut) {
            selection.cutSelection(context);
            com.gtceu.calcboard.api.storage.NodeClipboard.getInstance().copy(null, Set.of());
        } else selection.deleteSelection(context);
    }

    public static IBoardScreenContext contextFor(FlowGraph graph) {
        return (IBoardScreenContext) Proxy.newProxyInstance(IBoardScreenContext.class.getClassLoader(),
                new Class<?>[]{IBoardScreenContext.class}, (proxy, method, args) -> {
                    if (method.getName().equals("ensureEditPermission")) return true;
                    if (method.getName().equals("getGraph")) return graph;
                    if (method.getName().equals("toCanvasX") || method.getName().equals("toCanvasY")) return args[0];
                    if (method.getName().equals("recordCommand")) graph.getHistoryManager().record((BoardCommand) args[0]);
                    return null;
                });
    }

    @Test
    public void testUndoCollapseRemovesSubPageAndPreventsProliferation() {
        BoardPage mainPage = BoardManager.getInstance().getPageManager().getActivePage();
        FlowGraph graph = mainPage.getGraph();
        HistoryManager historyManager = mainPage.getHistoryManager();

        int initialPageCount = BoardManager.getInstance().getPages().size();
        Assertions.assertEquals(1, initialPageCount);

        RecipeNode n1 = RecipeNode.create("Chemical Reactor 1", 100, 20, GTVoltageTier.MV);
        n1.setPos(100, 100);
        IngredientStack acid = IngredientStack.fluid(ResourceLocation.tryParse("gtceu:sulfuric_acid"), "Sulfuric Acid", 250);
        IngredientStack intermediate = IngredientStack.fluid(ResourceLocation.tryParse("gtceu:diluted_acid"), "Diluted Acid", 250);
        n1.getInputs().add(acid);
        n1.getOutputs().add(intermediate);

        RecipeNode n2 = RecipeNode.create("Chemical Reactor 2", 100, 20, GTVoltageTier.MV);
        n2.setPos(300, 100);
        IngredientStack resin = IngredientStack.fluid(ResourceLocation.tryParse("gtceu:epoxy_resin"), "Epoxy Resin", 1000);
        n2.getInputs().add(intermediate);
        n2.getOutputs().add(resin);

        graph.addNode(n1);
        graph.addNode(n2);
        graph.addConnection(n1.getId(), 0, n2.getId(), 0);

        List<RecipeNode> origNodes = new ArrayList<>(graph.getNodes());
        List<FlowGraph.ConnectionEdge> origEdges = new ArrayList<>(graph.getConnections());

        // First Collapse: Group into Module
        RecipeNode moduleNode1 = graph.groupIntoModule(Set.of(n1.getId(), n2.getId()), "Epoxy Module 1");
        Assertions.assertNotNull(moduleNode1);
        String subPageId1 = moduleNode1.getSubPageId();
        Assertions.assertNotNull(subPageId1);

        List<RecipeNode> groupedNodes1 = new ArrayList<>();
        for (RecipeNode n : origNodes) {
            if (!graph.getNodes().contains(n)) groupedNodes1.add(n);
        }
        List<FlowGraph.ConnectionEdge> rewires1 = new ArrayList<>(graph.getConnections());

        historyManager.record(new BoardCommand.GroupModuleCommand(groupedNodes1, moduleNode1, origEdges, rewires1));

        Assertions.assertEquals(2, BoardManager.getInstance().getPages().size(), "SubPage must be added on collapse");
        Assertions.assertTrue(BoardManager.getInstance().getPage(subPageId1).isPresent());

        // Undo First Collapse
        historyManager.undo(graph);

        // SubPage must be cleaned up from BoardManager on undo, preventing orphan page accumulation
        Assertions.assertTrue(
                BoardManager.getInstance().getPage(subPageId1).isEmpty(),
                "SubPage must be removed from BoardManager upon undoing module collapse"
        );
        Assertions.assertEquals(
                initialPageCount,
                BoardManager.getInstance().getPages().size(),
                "Total page count must return to initial state on undo"
        );

        // Second Collapse and Undo to verify no proliferation
        origNodes = new ArrayList<>(graph.getNodes());
        origEdges = new ArrayList<>(graph.getConnections());
        RecipeNode moduleNode2 = graph.groupIntoModule(Set.of(n1.getId(), n2.getId()), "Epoxy Module 2");
        Assertions.assertNotNull(moduleNode2);
        String subPageId2 = moduleNode2.getSubPageId();

        List<RecipeNode> groupedNodes2 = new ArrayList<>();
        for (RecipeNode n : origNodes) {
            if (!graph.getNodes().contains(n)) groupedNodes2.add(n);
        }
        List<FlowGraph.ConnectionEdge> rewires2 = new ArrayList<>(graph.getConnections());

        historyManager.record(new BoardCommand.GroupModuleCommand(groupedNodes2, moduleNode2, origEdges, rewires2));
        Assertions.assertEquals(2, BoardManager.getInstance().getPages().size());

        historyManager.undo(graph);
        Assertions.assertEquals(
                initialPageCount,
                BoardManager.getInstance().getPages().size(),
                "Repeated undo must prevent subpage proliferation"
        );

        // Redo Second Collapse
        historyManager.redo(graph);
        Assertions.assertEquals(
                2,
                BoardManager.getInstance().getPages().size(),
                "Redo must restore the module SubPage in BoardManager"
        );
        Assertions.assertTrue(
                BoardManager.getInstance().getPage(subPageId2).isPresent(),
                "SubPage must be restored upon redo"
        );
    }
}
