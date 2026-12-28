package com.gtceu.calcboard.api.history.command;

import com.gtceu.calcboard.api.history.BoardCommand;
import com.gtceu.calcboard.api.model.FlowGraph;

import java.util.*;

/**
 * Batch command aggregating multiple individual commands (e.g. Auto Ratio, Auto Connect, Max Flow).
 */
public class CompoundCommand implements BoardCommand {
    private final List<BoardCommand> commands;
    private final String description;

    public CompoundCommand(List<BoardCommand> commands, String description) {
        this.commands = new ArrayList<>(commands);
        this.description = description;
    }

    @Override
    public boolean readyForUndo(FlowGraph graph) {
        return commands.stream().allMatch(command -> command.readyForUndo(graph));
    }

    @Override
    public void undo(FlowGraph graph) {
        for (int i = commands.size() - 1; i >= 0; i--) {
            commands.get(i).undo(graph);
        }
    }

    @Override
    public boolean readyForRedo(FlowGraph graph) {
        return commands.stream().allMatch(command -> command.readyForRedo(graph));
    }

    @Override
    public void redo(FlowGraph graph) {
        for (BoardCommand cmd : commands) {
            cmd.redo(graph);
        }
    }

    @Override
    public String getDescription() {
        return description != null ? description : "Batch operation (" + commands.size() + " actions)";
    }
}
