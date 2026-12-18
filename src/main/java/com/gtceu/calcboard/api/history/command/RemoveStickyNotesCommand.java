package com.gtceu.calcboard.api.history.command;

import com.gtceu.calcboard.api.history.BoardCommand;
import com.gtceu.calcboard.api.model.CanvasStickyNote;
import com.gtceu.calcboard.api.model.FlowGraph;

import java.util.*;

/**
 * Removal of one or more sticky notes.
 */
public class RemoveStickyNotesCommand implements BoardCommand {
    private final List<CanvasStickyNote> notes;
    private final String description;

    public RemoveStickyNotesCommand(List<CanvasStickyNote> notes, String description) {
        this.notes = new ArrayList<>(notes);
        this.description = description;
    }

    public RemoveStickyNotesCommand(CanvasStickyNote note, String description) {
        this(List.of(note), description);
    }

    @Override
    public void undo(FlowGraph graph) {
        for (CanvasStickyNote note : notes) {
            if (!graph.getStickyNotes().contains(note)) {
                graph.addStickyNote(note);
            }
        }
    }

    @Override
    public void redo(FlowGraph graph) {
        for (CanvasStickyNote note : notes) {
            graph.removeStickyNote(note);
        }
    }

    @Override
    public String getDescription() {
        return description != null ? description : "Remove " + notes.size() + " sticky notes";
    }
}
