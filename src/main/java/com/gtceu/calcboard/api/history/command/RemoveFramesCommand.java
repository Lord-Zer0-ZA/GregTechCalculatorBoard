package com.gtceu.calcboard.api.history.command;

import com.gtceu.calcboard.api.history.BoardCommand;
import com.gtceu.calcboard.api.model.CanvasGroupFrame;
import com.gtceu.calcboard.api.model.FlowGraph;

import java.util.*;

/**
 * Removal of one or more group frames.
 */
public class RemoveFramesCommand implements BoardCommand {
    private final List<CanvasGroupFrame> frames;
    private final String description;

    public RemoveFramesCommand(List<CanvasGroupFrame> frames, String description) {
        this.frames = new ArrayList<>(frames);
        this.description = description;
    }

    public RemoveFramesCommand(CanvasGroupFrame frame, String description) {
        this(List.of(frame), description);
    }

    @Override
    public void undo(FlowGraph graph) {
        for (CanvasGroupFrame frame : frames) {
            if (!graph.getFrames().contains(frame)) {
                graph.addFrame(frame);
            }
        }
    }

    @Override
    public void redo(FlowGraph graph) {
        for (CanvasGroupFrame frame : frames) {
            graph.removeFrame(frame);
        }
    }

    @Override
    public String getDescription() {
        return description != null ? description : "Remove " + frames.size() + " frames";
    }
}
