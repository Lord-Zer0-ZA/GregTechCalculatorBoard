package com.gtceu.calcboard.api.history.command;

import com.gtceu.calcboard.api.history.BoardCommand;
import com.gtceu.calcboard.api.model.FlowGraph;


/**
 * Wire severance / disconnection.
 */
public class DisconnectWireCommand implements BoardCommand {
    private final FlowGraph.ConnectionEdge edge;

    public DisconnectWireCommand(FlowGraph.ConnectionEdge edge) {
        this.edge = edge;
    }

    @Override
    public void undo(FlowGraph graph) {
        graph.addConnection(edge);
    }

    @Override
    public void redo(FlowGraph graph) {
        graph.removeConnection(edge);
    }

    @Override
    public String getDescription() {
        return "Disconnect wire";
    }
}
