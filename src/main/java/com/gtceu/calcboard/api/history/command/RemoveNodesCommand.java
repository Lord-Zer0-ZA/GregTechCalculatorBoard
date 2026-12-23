package com.gtceu.calcboard.api.history.command;

import com.gtceu.calcboard.api.history.BoardCommand;
import com.gtceu.calcboard.api.model.CanvasGroupFrame;
import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.api.model.RecipeNode;

import com.gtceu.calcboard.api.storage.BoardPage;
import com.gtceu.calcboard.api.storage.WorkspacePageRegistry;

import java.util.*;

/**
 * Removal (Delete / Cut) of one or more recipe nodes and their associated wires.
 */
public class RemoveNodesCommand implements BoardCommand {
    private final List<RecipeNode> nodes;
    private final List<FlowGraph.ConnectionEdge> edges;
    private final Map<CanvasGroupFrame, List<String>> frameMembers = new HashMap<>();
    private final String description;
    private final List<BoardPage> capturedSubPages;

    public RemoveNodesCommand(List<RecipeNode> nodes, List<FlowGraph.ConnectionEdge> edges, String description, List<BoardPage> capturedSubPages) {
        this.nodes = new ArrayList<>(nodes);
        this.edges = new ArrayList<>(edges);
        this.description = description;
        this.capturedSubPages = capturedSubPages == null ? capturePages(nodes) : List.copyOf(capturedSubPages);
    }

    private static List<BoardPage> capturePages(List<RecipeNode> nodes) {
        if (nodes.isEmpty()) return List.of();
        var workspace = WorkspacePageRegistry.getHandler(nodes.get(0).getParentGraph());
        List<BoardPage> pages = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (RecipeNode node : nodes) {
            if (!node.isModule() || node.getSubPageId().isEmpty()) continue;
            BoardPage child = workspace.resolvePage(node.getSubPageId());
            if (child == null || !child.isModuleSubPage() || !node.getId().equals(child.getParentModuleNodeId())) continue;
            if (seen.add(child.getId())) pages.add(child);
        }
        // Local removal prunes descendants by parent ID, even without a matching graph node.
        for (int i = 0; i < pages.size(); i++) {
            BoardPage page = pages.get(i);
            for (String id : workspace.moduleChildren(page.getId())) {
                if (seen.add(id)) pages.add(workspace.resolvePage(id));
            }
        }
        return pages;
    }

    public boolean readyForRemoval(FlowGraph graph) {
        var workspace = WorkspacePageRegistry.getHandler(graph);
        boolean ready = true;
        for (BoardPage page : capturedSubPages) {
            ready &= workspace.readyForRemoval(page.getId());
        }
        return ready;
    }

    public RemoveNodesCommand(List<RecipeNode> nodes, List<FlowGraph.ConnectionEdge> edges, String description) {
        this(nodes, edges, description, null);
    }

    @Override
    public void undo(FlowGraph graph) {
        for (RecipeNode n : nodes) {
            if (!graph.getNodes().contains(n)) {
                graph.addNode(n);
            }
        }
        frameMembers.forEach((frame, members) -> {
            frame.getContainedNodeIds().clear();
            members.forEach(frame::addNode);
        });
        for (FlowGraph.ConnectionEdge e : edges) {
            graph.addConnection(e);
        }
        var workspace = WorkspacePageRegistry.getHandler(graph);
        for (BoardPage page : capturedSubPages) {
            workspace.restoreModuleSubPage(page);
        }
    }

    @Override
    public void redo(FlowGraph graph) {
        // Removing a node also edits surviving frames. Preserve their member order.
        frameMembers.clear();
        for (CanvasGroupFrame frame : graph.getFrames()) {
            if (nodes.stream().anyMatch(node -> frame.containsNode(node.getId()))) {
                frameMembers.put(frame, List.copyOf(frame.getContainedNodeIds()));
            }
        }
        for (FlowGraph.ConnectionEdge e : edges) {
            graph.removeConnection(e);
        }
        for (RecipeNode n : nodes) {
            graph.removeNode(n);
        }
        var workspace = WorkspacePageRegistry.getHandler(graph);
        for (int i = capturedSubPages.size() - 1; i >= 0; i--) {
            workspace.removeModuleSubPage(capturedSubPages.get(i).getId());
        }
    }

    @Override
    public String getDescription() {
        return description != null ? description : "Remove " + nodes.size() + " components";
    }
}
