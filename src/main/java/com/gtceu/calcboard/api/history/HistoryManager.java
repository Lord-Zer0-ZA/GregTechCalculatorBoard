package com.gtceu.calcboard.api.history;

import com.gtceu.calcboard.api.model.FlowGraph;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.BooleanSupplier;

/**
 * Manages the per-page Undo and Redo command history using a lightweight vector/delta model.
 */
public class HistoryManager {
    private static final int MAX_HISTORY = 100;

    private final Deque<BoardCommand> undoStack = new ArrayDeque<>();
    private final Deque<BoardCommand> redoStack = new ArrayDeque<>();

    public void record(BoardCommand command) {
        if (command == null) return;
        undoStack.push(command);
        redoStack.clear();
        while (undoStack.size() > MAX_HISTORY) {
            undoStack.removeLast();
        }
    }

    public BoardCommand undo(FlowGraph graph) {
        return undo(graph, () -> true);
    }

    public BoardCommand undo(FlowGraph graph, BooleanSupplier allowEdit) {
        if (undoStack.isEmpty() || graph == null || !undoStack.peek().readyForUndo(graph)) return null;
        if (!allowEdit.getAsBoolean()) return null;
        BoardCommand cmd = undoStack.pop();
        cmd.undo(graph);
        redoStack.push(cmd);
        return cmd;
    }

    public BoardCommand redo(FlowGraph graph) {
        return redo(graph, () -> true);
    }

    public BoardCommand redo(FlowGraph graph, BooleanSupplier allowEdit) {
        if (redoStack.isEmpty() || graph == null || !redoStack.peek().readyForRedo(graph)) return null;
        if (!allowEdit.getAsBoolean()) return null;
        BoardCommand cmd = redoStack.pop();
        cmd.redo(graph);
        undoStack.push(cmd);
        return cmd;
    }

    public boolean canUndo() {
        return !undoStack.isEmpty();
    }

    public boolean canRedo() {
        return !redoStack.isEmpty();
    }

    public BoardCommand peekUndo() {
        return undoStack.peek();
    }

    public BoardCommand peekRedo() {
        return redoStack.peek();
    }

    public void clear() {
        undoStack.clear();
        redoStack.clear();
    }
}

