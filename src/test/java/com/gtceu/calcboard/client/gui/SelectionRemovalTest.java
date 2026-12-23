package com.gtceu.calcboard.client.gui;

import com.gtceu.calcboard.api.model.CanvasGroupFrame;
import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.model.SubPageModuleUndoRedoBugTest;
import com.gtceu.calcboard.api.storage.NodeClipboard;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SelectionRemovalTest {
    private final FlowGraph graph = new FlowGraph();
    private final BoardSelectionModel selection = new BoardSelectionModel();
    private final RecipeNode first = RecipeNode.create("First", 100, 20, GTVoltageTier.MV);
    private final RecipeNode second = RecipeNode.create("Second", 100, 20, GTVoltageTier.MV);
    private final CanvasGroupFrame frame = CanvasGroupFrame.createFromNodes("Pool", List.of(first, second), 0);

    SelectionRemovalTest() {
        graph.addNode(first);
        graph.addNode(second);
        graph.addFrame(frame);
    }

    @AfterEach
    void clearClipboard() {
        NodeClipboard.getInstance().copy(null, Set.of());
    }

    @Test
    void cutOneLayer() {
        selection.select(first.getId(), false);
        checkCompoundCut();
    }

    @Test
    void cutFrameAlone() {
        selection.selectFrame(frame.getId(), false);
        checkCompoundCut();
    }

    private void checkCompoundCut() {
        first.setCompoundMetadata("layers", 0, 2, first.getId());
        second.setCompoundMetadata("layers", 1, 2, first.getId());
        frame.setCompoundFrame(true);
        frame.setCompoundGroupId("layers");
        var outside = RecipeNode.create("Outside", 100, 20, GTVoltageTier.MV);
        graph.addNode(outside);
        var wire = new FlowGraph.ConnectionEdge(second.getId(), 0, outside.getId(), 0, 2, 4, 3);
        graph.addConnection(wire);
        selection.cutSelection(SubPageModuleUndoRedoBugTest.contextFor(graph));
        for (int i = 0; i < 2; i++) {
            if (i > 0) graph.getHistoryManager().redo(graph);
            assertEquals(List.of(outside), graph.getNodes());
            assertTrue(graph.getFrames().isEmpty());
            assertTrue(graph.getConnections().isEmpty());
            graph.getHistoryManager().undo(graph);
            assertSame(first, graph.findNodeById(first.getId()));
            assertSame(second, graph.findNodeById(second.getId()));
            assertEquals(List.of(frame), graph.getFrames());
            assertEquals(Set.of(first.getId(), second.getId()), frame.getContainedNodeIds());
            assertEquals(List.of(wire), graph.getConnections());
        }
        var paste = NodeClipboard.getInstance().paste(new FlowGraph(), 0, 0);
        assertEquals(2, paste.nodes().size());
        assertEquals(2, paste.frames().get(0).getContainedNodeIds().size());
    }

    @Test
    void sharedPoolRetainsMemberOrderAfterCutAndDelete() {
        frame.setSharedMachineFrame(true);
        for (boolean cut : List.of(true, false)) {
            SubPageModuleUndoRedoBugTest.removeSelection(graph, first, cut);
            assertEquals(Set.of(second.getId()), frame.getContainedNodeIds());
            graph.getHistoryManager().undo(graph);
            assertEquals(List.of(first.getId(), second.getId()), List.copyOf(frame.getContainedNodeIds()));
        }
    }
}
