package com.gtceu.calcboard.api.history.command;

import com.gtceu.calcboard.api.history.BoardCommand;
import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.storage.BoardPage;

import java.util.*;

/**
 * Addition of one or more recipe nodes and their internal connections.
 */
public class AddNodesCommand implements BoardCommand {
    private final RemoveNodesCommand removal;

    public AddNodesCommand(List<RecipeNode> nodes, List<FlowGraph.ConnectionEdge> edges, String description) {
        this(nodes, edges, description, List.of());
    }

    public AddNodesCommand(List<RecipeNode> nodes, List<FlowGraph.ConnectionEdge> edges, String description, List<BoardPage> pages) {
        removal = new RemoveNodesCommand(nodes, edges != null ? edges : List.of(),
                description != null ? description : "Add " + nodes.size() + " components", pages);
    }

    public AddNodesCommand(RecipeNode node, String description) {
        this(List.of(node), Collections.emptyList(), description);
    }

    @Override
    public boolean readyForUndo(FlowGraph graph) {
        return removal.readyForRedo(graph);
    }

    @Override
    public void undo(FlowGraph graph) {
        removal.redo(graph);
    }

    @Override
    public void redo(FlowGraph graph) {
        removal.undo(graph);
    }

    @Override
    public String getDescription() {
        return removal.getDescription();
    }
}
