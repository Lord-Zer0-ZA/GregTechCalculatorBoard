package com.gtceu.calcboard.api.solver;

import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.api.model.IngredientStack;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.model.SubPageModuleUndoRedoBugTest;
import com.gtceu.calcboard.api.storage.NodeClipboard;
import com.gtceu.calcboard.api.type.FlowSplitMode;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import com.gtceu.calcboard.client.gui.BoardSelectionModel;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class WireRemappingTest {
    private final FlowGraph graph = new FlowGraph();
    private final RecipeNode junction = RecipeNode.createReroute(0, 0);
    private final List<Double> weights = List.of(3.0, 1.0, 0.0);

    WireRemappingTest() {
        junction.setJunctionSplitMode(FlowSplitMode.WEIGHTED);
        junction.getOutputs().add(water());
        graph.addNode(junction);
        for (double weight : weights) {
            var target = RecipeNode.create("Machine " + weight, 20, 30, GTVoltageTier.LV);
            target.getInputs().add(water());
            graph.addNode(target);
            graph.addConnection(junction.getId(), 0, target.getId(), 0, 2, 4, weight);
        }
    }

    private static IngredientStack water() {
        return IngredientStack.fluid(ResourceLocation.tryParse("minecraft:water"), "Water", 200);
    }

    private void checkSplit(FlowGraph board) {
        var source = board.getNodes().stream().filter(RecipeNode::isReroute).findFirst().orElseThrow();
        var rates = FlowBalanceMatrixSolver.calculateOutgoingEdgeAllocations(board, source, 0, 2);
        for (double weight : weights) {
            var target = board.getNodes().stream().filter(n -> n.getName().equals("Machine " + weight)).findFirst().orElseThrow();
            var edge = new FlowGraph.ConnectionEdge(source.getId(), 0, target.getId(), 0, 2, 4, weight);
            assertTrue(board.getConnections().contains(edge), edge::toString);
            assertEquals(weight / 2, rates.getOrDefault(edge, 0.0), 0.0001);
        }
    }

    @Test
    void pasteUndoRedo() {
        checkSplit(graph);
        var copy = new FlowGraph();
        var clipboard = NodeClipboard.getInstance();
        try {
            clipboard.copy(graph, graph.getNodes().stream().map(RecipeNode::getId).collect(Collectors.toSet()));
            new BoardSelectionModel().pasteSelection(SubPageModuleUndoRedoBugTest.contextFor(copy), 0, 0);
            checkSplit(copy);
            copy.getHistoryManager().undo(copy);
            assertTrue(copy.getConnections().isEmpty());
            copy.getHistoryManager().redo(copy);
            checkSplit(copy);
        } finally {
            clipboard.copy(null, Set.of());
        }
    }

    @Test
    void groupAndExpand() {
        checkSplit(graph);
        var target = graph.getNodes().get(1);
        target.getOutputs().add(water());
        var sink = RecipeNode.create("Sink", 20, 30, GTVoltageTier.LV);
        sink.getInputs().add(water());
        graph.addNode(sink);
        graph.addConnection(target.getId(), 0, sink.getId(), 0, 5, 6, 7);
        var original = Set.copyOf(graph.getConnections());
        var module = graph.groupIntoModule(Set.of(target.getId()), target.getName());
        checkSplit(graph);
        assertTrue(graph.getConnections().contains(new FlowGraph.ConnectionEdge(module.getId(), 0, sink.getId(), 0, 5, 6, 7)));
        assertEquals(Set.of(3.0, 7.0), module.getSubGraph().getConnections().stream()
                .map(FlowGraph.ConnectionEdge::weight).collect(Collectors.toSet()));
        assertTrue(graph.expandModule(module));
        assertEquals(original, Set.copyOf(graph.getConnections()));
        checkSplit(graph);
    }
}
