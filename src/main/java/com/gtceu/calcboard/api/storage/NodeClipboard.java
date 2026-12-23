package com.gtceu.calcboard.api.storage;

import com.gtceu.calcboard.api.model.CanvasGroupFrame;
import com.gtceu.calcboard.api.model.CanvasStickyNote;
import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.property.NodeProperties;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.StringTag;

import javax.annotation.Nonnull;
import java.util.*;

import static java.util.Objects.requireNonNull;

public class NodeClipboard {
    private static final NodeClipboard INSTANCE = new NodeClipboard();

    public static NodeClipboard getInstance() {
        return INSTANCE;
    }

    public record PasteResult(
            List<RecipeNode> nodes,
            List<CanvasStickyNote> notes,
            List<CanvasGroupFrame> frames,
            List<FlowGraph.ConnectionEdge> edges,
            List<BoardPage> pages
    ) {
        private static final PasteResult EMPTY = new PasteResult(List.of(), List.of(), List.of(), List.of());

        public PasteResult(List<RecipeNode> nodes, List<CanvasStickyNote> notes, List<CanvasGroupFrame> frames,
                           List<FlowGraph.ConnectionEdge> edges) {
            this(nodes, notes, frames, edges, List.of());
        }

        public boolean isEmpty() {
            return nodes.isEmpty() && notes.isEmpty() && frames.isEmpty();
        }

        public int size() {
            return nodes.size() + notes.size() + frames.size();
        }
    }

    private CompoundTag clipboardData = null;

    private NodeClipboard() {}

    public boolean hasContent() {
        if (clipboardData == null) return false;
        return (clipboardData.contains("nodes", Tag.TAG_LIST) && !clipboardData.getList("nodes", Tag.TAG_COMPOUND).isEmpty())
            || (clipboardData.contains("notes", Tag.TAG_LIST) && !clipboardData.getList("notes", Tag.TAG_COMPOUND).isEmpty())
            || (clipboardData.contains("frames", Tag.TAG_LIST) && !clipboardData.getList("frames", Tag.TAG_COMPOUND).isEmpty());
    }

    public void copy(FlowGraph graph, Set<String> selectedNodeIds) {
        copy(graph, selectedNodeIds, Collections.emptySet(), Collections.emptySet());
    }

    public void copy(FlowGraph graph, Set<String> selectedNodeIds, Set<String> selectedNoteIds, Set<String> selectedFrameIds) {
        tryCopy(graph, selectedNodeIds, selectedNoteIds, selectedFrameIds);
    }

    public boolean tryCopy(FlowGraph graph, Set<String> selectedNodeIds, Set<String> selectedNoteIds, Set<String> selectedFrameIds) {
        if (graph == null) {
            clipboardData = null;
            return false;
        }

        List<RecipeNode> selectedNodes = new ArrayList<>();
        Set<String> effectiveNodeIds = collectEffectiveNodeIds(graph, selectedNodeIds);

        for (RecipeNode n : graph.getNodes()) {
            if (effectiveNodeIds.contains(n.getId())) {
                selectedNodes.add(n);
            }
        }

        List<CanvasStickyNote> selectedNotes = new ArrayList<>();
        if (selectedNoteIds != null) {
            for (CanvasStickyNote note : graph.getStickyNotes()) {
                if (selectedNoteIds.contains(note.getId())) {
                    selectedNotes.add(note);
                }
            }
        }

        List<CanvasGroupFrame> selectedFrames = new ArrayList<>();
        Set<String> effectiveFrameIds = new HashSet<>();
        if (selectedFrameIds != null) {
            effectiveFrameIds.addAll(selectedFrameIds);
        }
        for (RecipeNode n : selectedNodes) {
            if (n.isCompoundNode()) {
                CanvasGroupFrame cFrame = graph.findCompoundFrame(n.getCompoundGroupId());
                if (cFrame != null) {
                    effectiveFrameIds.add(cFrame.getId());
                }
            }
        }
        for (CanvasGroupFrame frame : graph.getFrames()) {
            if (effectiveFrameIds.contains(frame.getId())) {
                selectedFrames.add(frame);
            }
        }

        if (selectedNodes.isEmpty() && selectedNotes.isEmpty() && selectedFrames.isEmpty()) {
            clipboardData = null;
            return false;
        }

        double sumX = 0, sumY = 0;
        int count = 0;
        for (RecipeNode n : selectedNodes) {
            sumX += n.getPosX();
            sumY += n.getPosY();
            count++;
        }
        for (CanvasStickyNote note : selectedNotes) {
            sumX += note.getPosX();
            sumY += note.getPosY();
            count++;
        }
        for (CanvasGroupFrame frame : selectedFrames) {
            sumX += frame.getPosX();
            sumY += frame.getPosY();
            count++;
        }

        double centerX = count > 0 ? sumX / count : 0.0;
        double centerY = count > 0 ? sumY / count : 0.0;

        CompoundTag tag = new CompoundTag();
        tag.putDouble("centerX", centerX);
        tag.putDouble("centerY", centerY);

        CompoundTag pages = new CompoundTag();
        if (!capturePages(selectedNodes, WorkspacePageRegistry.getHandler(graph), pages, new HashSet<>())) return false;
        tag.put("pages", pages);

        ListTag nodeList = new ListTag();
        for (RecipeNode n : selectedNodes) {
            nodeList.add(n.serializeNBT());
        }
        tag.put("nodes", nodeList);

        ListTag noteList = new ListTag();
        for (CanvasStickyNote note : selectedNotes) {
            noteList.add(note.serializeNBT());
        }
        tag.put("notes", noteList);

        ListTag frameList = new ListTag();
        for (CanvasGroupFrame frame : selectedFrames) {
            frameList.add(frame.serializeNBT());
        }
        tag.put("frames", frameList);

        ListTag edgeList = new ListTag();
        if (!effectiveNodeIds.isEmpty()) {
            for (FlowGraph.ConnectionEdge edge : graph.getConnections()) {
                if (effectiveNodeIds.contains(edge.fromNodeId()) && effectiveNodeIds.contains(edge.toNodeId())) {
                    edgeList.add(edge.serializeNBT());
                }
            }
        }
        tag.put("connections", edgeList);

        this.clipboardData = tag;
        return true;
    }

    private static boolean capturePages(List<RecipeNode> nodes, IWorkspacePageHandler workspace,
                                        CompoundTag pages, Set<String> path) {
        for (RecipeNode node : nodes) {
            String id = node.getSubPageId();
            if (id.isEmpty() || pages.contains(id)) continue;
            if (!path.add(id)) return false;
            BoardPage page = workspace.resolvePage(id);
            if (page == null || !page.isModuleSubPage() || !workspace.readyForRemoval(id)) return false;
            if (!capturePages(page.getGraph().getNodes(), workspace, pages, path)) return false;
            pages.put(id, page.serializeNBT());
            path.remove(id);
        }
        return true;
    }

    private static void clonePages(List<RecipeNode> nodes, String parentId, CompoundTag snapshots, List<BoardPage> pages) {
        for (RecipeNode node : nodes) {
            String id = node.getSubPageId();
            if (id.isEmpty()) continue;
            CompoundTag tag = snapshots.getCompound(id).copy();
            tag.putString("id", UUID.randomUUID().toString());
            remapContents(tag.getCompound("graph"), node);
            BoardPage page = BoardPage.deserializeNBT(tag);
            page.setParentPageId(parentId);
            page.setParentModuleNodeId(node.getId());
            node.setSubPageId(page.getId());
            node.setSubGraph(page.getGraph());
            pages.add(page);
            clonePages(page.getGraph().getNodes(), page.getId(), snapshots, pages);
        }
    }

    // Expansion moves these objects into the parent graph alongside the original machines.
    private static void remapContents(CompoundTag graph, RecipeNode module) {
        Map<String, String> ids = new HashMap<>();
        Map<String, String> groups = new HashMap<>();
        ListTag nodes = graph.getList("nodes", Tag.TAG_COMPOUND);
        for (int i = 0; i < nodes.size(); i++) {
            CompoundTag node = nodes.getCompound(i);
            String id = UUID.randomUUID().toString();
            ids.put(node.getString("id"), id);
            node.putString("id", id);
        }
        for (int i = 0; i < nodes.size(); i++) {
            CompoundTag props = nodes.getCompound(i).getCompound("properties");
            String group = props.getString(NodeProperties.COMPOUND_GROUP_ID.getId());
            if (group.isEmpty()) continue;
            String newGroup = groups.computeIfAbsent(group, key -> UUID.randomUUID().toString());
            props.putString(NodeProperties.COMPOUND_GROUP_ID.getId(), requireNonNull(newGroup));
            remapId(props, NodeProperties.COMPOUND_MASTER_NODE_ID.getId(), ids);
        }
        ListTag edges = graph.getList("connections", Tag.TAG_COMPOUND);
        for (int i = 0; i < edges.size(); i++) {
            remapId(edges.getCompound(i), "fromNode", ids);
            remapId(edges.getCompound(i), "toNode", ids);
        }
        ListTag frames = graph.getList("frames", Tag.TAG_COMPOUND);
        for (int i = 0; i < frames.size(); i++) {
            CompoundTag frame = frames.getCompound(i);
            frame.putString("id", UUID.randomUUID().toString());
            remapId(frame, "compoundGroupId", groups);
            ListTag members = frame.getList("nodes", Tag.TAG_STRING);
            for (int j = 0; j < members.size(); j++) {
                String old = members.getString(j);
                String mapped = ids.get(old);
                if (mapped != null) members.set(j, StringTag.valueOf(mapped));
            }
        }
        ListTag notes = graph.getList("stickyNotes", Tag.TAG_COMPOUND);
        for (int i = 0; i < notes.size(); i++) notes.getCompound(i).putString("id", UUID.randomUUID().toString());
        module.getInputPinNodeIds().replaceAll(id -> ids.getOrDefault(id, id));
        module.getOutputPinNodeIds().replaceAll(id -> ids.getOrDefault(id, id));
        for (var origins : List.of(module.getModuleInputOrigins(), module.getModuleOutputOrigins())) {
            for (var ports : origins) {
                ports.replaceAll(p -> {
                    String mapped = ids.get(p.internalNodeId());
                    return mapped == null ? p : new RecipeNode.PortOrigin(mapped, p.internalPortIndex());
                });
            }
        }
    }

    private static void remapId(CompoundTag tag, @Nonnull String key, Map<String, String> ids) {
        String id = ids.get(tag.getString(key));
        if (id != null) tag.putString(key, id);
    }

    private Set<String> collectEffectiveNodeIds(FlowGraph graph, Set<String> selectedNodeIds) {
        if (selectedNodeIds == null || selectedNodeIds.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> effective = new HashSet<>(selectedNodeIds);
        for (RecipeNode n : graph.getNodes()) {
            if (selectedNodeIds.contains(n.getId()) && n.isCompoundNode()) {
                addCompoundSiblings(graph, n.getCompoundGroupId(), effective);
            }
        }
        return effective;
    }

    private void addCompoundSiblings(FlowGraph graph, String groupId, Set<String> target) {
        List<RecipeNode> siblings = graph.findCompoundSiblingNodes(groupId);
        for (RecipeNode sib : siblings) {
            target.add(sib.getId());
        }
    }

    public PasteResult paste(FlowGraph graph, double targetCanvasX, double targetCanvasY) {
        if (graph == null || !hasContent()) {
            return PasteResult.EMPTY;
        }

        double origCenterX = clipboardData.getDouble("centerX");
        double origCenterY = clipboardData.getDouble("centerY");
        double offsetX = targetCanvasX - origCenterX;
        double offsetY = targetCanvasY - origCenterY;

        ListTag nodeList = clipboardData.getList("nodes", Tag.TAG_COMPOUND);
        ListTag noteList = clipboardData.getList("notes", Tag.TAG_COMPOUND);
        ListTag frameList = clipboardData.getList("frames", Tag.TAG_COMPOUND);
        ListTag edgeList = clipboardData.getList("connections", Tag.TAG_COMPOUND);

        Map<String, RecipeNode> idMap = new HashMap<>();
        List<RecipeNode> newNodes = new ArrayList<>();
        List<CanvasStickyNote> newNotes = new ArrayList<>();
        List<CanvasGroupFrame> newFrames = new ArrayList<>();

        Map<String, String> compoundGroupRemap = new HashMap<>();
        Map<String, String> compoundMasterRemap = new HashMap<>();

        for (int i = 0; i < nodeList.size(); i++) {
            RecipeNode origNode = RecipeNode.deserializeNBT(nodeList.getCompound(i));
            String oldId = origNode.getId();

            String newId = UUID.randomUUID().toString();
            RecipeNode newNode = origNode.copy(newId);
            newNode.setPos(origNode.getPosX() + offsetX, origNode.getPosY() + offsetY);

            if (origNode.isCompoundNode()) {
                String oldGroupId = origNode.getCompoundGroupId();
                String newGroupId = compoundGroupRemap.computeIfAbsent(oldGroupId, k -> UUID.randomUUID().toString());
                if (origNode.isCompoundMaster()) {
                    compoundMasterRemap.put(newGroupId, newId);
                }
            }

            idMap.put(oldId, newNode);
            newNodes.add(newNode);
        }

        List<BoardPage> pages = new ArrayList<>();
        CompoundTag snapshots = clipboardData.getCompound("pages");
        if (!snapshots.isEmpty()) {
            var workspace = WorkspacePageRegistry.getHandler(graph);
            BoardPage parent = workspace.findPageForGraph(graph);
            if (parent == null || parent.getGraph() != graph) return PasteResult.EMPTY;
            clonePages(newNodes, parent.getId(), snapshots, pages);
            pages.forEach(workspace::restoreModuleSubPage);
        }

        for (RecipeNode newNode : newNodes) {
            if (newNode.isCompoundNode()) {
                String oldGroupId = newNode.getCompoundGroupId();
                String newGroupId = compoundGroupRemap.get(oldGroupId);
                String newMasterId = compoundMasterRemap.getOrDefault(newGroupId, newNode.getId());
                newNode.setCompoundMetadata(newGroupId, newNode.getCompoundLayerIndex(), newNode.getCompoundTotalLayers(), newMasterId);
            }
            graph.addNode(newNode);
        }

        for (int i = 0; i < noteList.size(); i++) {
            CanvasStickyNote origNote = CanvasStickyNote.deserializeNBT(noteList.getCompound(i));
            CanvasStickyNote newNote = new CanvasStickyNote(
                UUID.randomUUID().toString(),
                origNote.getTitle(),
                origNote.getContent(),
                origNote.getColor(),
                origNote.getPosX() + offsetX,
                origNote.getPosY() + offsetY,
                origNote.getWidth(),
                origNote.getHeight()
            );
            newNotes.add(newNote);
            graph.addStickyNote(newNote);
        }

        for (int i = 0; i < frameList.size(); i++) {
            CanvasGroupFrame origFrame = CanvasGroupFrame.deserializeNBT(frameList.getCompound(i));
            CanvasGroupFrame newFrame = new CanvasGroupFrame(
                UUID.randomUUID().toString(),
                origFrame.getTitle(),
                origFrame.getColor(),
                origFrame.getPosX() + offsetX,
                origFrame.getPosY() + offsetY,
                origFrame.getWidth(),
                origFrame.getHeight()
            );
            newFrame.setNote(origFrame.getNote());
            if (origFrame.isCompoundFrame()) {
                newFrame.setCompoundFrame(true);
                String newGroupId = compoundGroupRemap.getOrDefault(origFrame.getCompoundGroupId(), origFrame.getCompoundGroupId());
                newFrame.setCompoundGroupId(newGroupId);
            }
            if (origFrame.isSharedMachineFrame()) {
                newFrame.setSharedMachineFrame(true);
                newFrame.setTargetPoolCapacity(origFrame.getTargetPoolCapacity());
            }
            for (String oldNid : origFrame.getContainedNodeIds()) {
                RecipeNode mapped = idMap.get(oldNid);
                if (mapped != null) {
                    newFrame.addNode(mapped.getId());
                }
            }
            newFrames.add(newFrame);
            graph.addFrame(newFrame);
        }

        List<FlowGraph.ConnectionEdge> newEdges = new ArrayList<>();
        for (int i = 0; i < edgeList.size(); i++) {
            FlowGraph.ConnectionEdge origEdge = FlowGraph.ConnectionEdge.deserializeNBT(edgeList.getCompound(i));
            RecipeNode newFrom = idMap.get(origEdge.fromNodeId());
            RecipeNode newTo = idMap.get(origEdge.toNodeId());
            if (newFrom != null && newTo != null) {
                var edge = new FlowGraph.ConnectionEdge(newFrom.getId(), origEdge.outputIndex(),
                        newTo.getId(), origEdge.inputIndex(), origEdge.fixedFlowLimit(), origEdge.priority(), origEdge.weight());
                graph.addConnection(edge);
                newEdges.add(edge);
            }
        }

        return new PasteResult(newNodes, newNotes, newFrames, newEdges, pages);
    }
}


