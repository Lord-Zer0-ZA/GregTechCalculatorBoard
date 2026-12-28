package com.gtceu.calcboard.api.solver;

import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.api.model.IngredientStack;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FixedPointEfficiencySolverTest {
    @Test
    void longLineRespectsFeedInEitherInsertionOrder() {
        for (boolean reversed : new boolean[]{false, true}) {
            FlowGraph graph = new FlowGraph();
            var iron = ResourceLocation.tryParse("minecraft:iron_ingot");
            var line = new ArrayList<RecipeNode>();
            for (int i = 0; i < 14; i++) {
                RecipeNode node = RecipeNode.create("Stage " + i, 20, 10, GTVoltageTier.LV);
                if (i > 0) node.addInput(IngredientStack.item(iron, "Iron", 2, 1));
                node.addOutput(IngredientStack.item(iron, "Iron", i == 0 ? 1 : 2, 1));
                line.add(node);
            }
            for (int i = 0; i < line.size(); i++) {
                graph.addNode(line.get(reversed ? line.size() - 1 - i : i));
            }
            for (int i = 1; i < line.size(); i++) {
                graph.addConnection(line.get(i - 1).getId(), 0, line.get(i).getId(), 0);
            }

            graph.computeNodeEfficiencies();

            assertEquals(1.0, line.get(line.size() - 1).getOutputSlotRate(0, true), 1e-6);
            for (int i = 1; i < line.size(); i++) {
                assertEquals(0.5, line.get(i).getEfficiency(), 1e-6, "Stage " + i);
            }
        }
    }

    @Test
    void coupledBauxiteReturnsBalanceAfterPriming() {
        for (boolean reversed : new boolean[]{false, true}) {
            for (boolean junction : new boolean[]{false, true}) {
                checkBauxiteLoop(reversed, junction, false);
                checkBauxiteLoop(reversed, junction, true);
            }
        }
    }

    private static void checkBauxiteLoop(boolean reversed, boolean junction, boolean lossy) {
        FlowGraph graph = new FlowGraph();
        var mixer = machine("Mixer");
        var cracker = machine("Slurry cracking unit");
        var reactor = machine("Slurry reactor");
        var sulfur = machine("Sulfur trioxide reactor");
        var separator = machine("Separator");
        var distillery = machine("Distillery");
        var centrifuge = machine("Centrifuge");
        var heater = machine("Heater");
        var furnace = machine("Blast furnace");
        RecipeNode[] nodes = {mixer, cracker, reactor, sulfur, separator, distillery, centrifuge, heater, furnace};
        double[] expected = {1, .125, .25, .004, .8, .5, 1, 1, .06};
        for (int i = 0; i < nodes.length; i++) graph.addNode(nodes[reversed ? nodes.length - 1 - i : i]);

        // Per-wire ratios from zero_loop, scaled to integral quantities.
        wire(graph, mixer, 160, cracker, 1280, false);
        wire(graph, cracker, 1280, reactor, 640, false);
        wire(graph, reactor, 160, sulfur, 10000, false);
        wire(graph, sulfur, lossy ? 9999 : 10000, reactor, 160, junction);
        wire(graph, reactor, 128, separator, 40, false);
        wire(graph, reactor, 400, distillery, 200, false);
        wire(graph, distillery, 200, centrifuge, 100, false);
        wire(graph, centrifuge, 100, heater, 4, false);
        // The two unwired water inputs are supplied independently of the heater.
        var water = heater.getInputs().get(0).getId();
        sulfur.addInput(IngredientStack.fluid(water, "Water", 10000));
        mixer.addInput(IngredientStack.fluid(water, "Water", 40));
        wire(graph, heater, 640, cracker, 80, false);
        wire(graph, distillery, 12, furnace, 100, false);
        wire(graph, separator, 3, furnace, 40, false);
        wire(graph, furnace, 400, mixer, 24, false);
        wire(graph, furnace, 800, mixer, 48, false);

        assertEquals(lossy, !FixedPointEfficiencySolver.precomputeDampedLoopMetas(graph, null).isEmpty());
        for (int pass = 0; pass < 2; pass++) {
            var efficiencies = graph.computeNodeEfficiencies();
            for (int i = 0; i < nodes.length; i++) {
                assertEquals(lossy ? 0 : expected[i], nodes[i].getEfficiency(), 1e-8,
                        nodes[i].getName() + " junction=" + junction + " reversed=" + reversed);
            }
            for (var edge : graph.getConnections()) {
                var target = graph.findNodeById(edge.toNodeId());
                if (target.isReroute()) continue;
                double supply = FlowEdgeAllocator.getEdgeAllocatedFlow(graph, edge, efficiencies);
                double demand = target.getInputSlotRate(edge.inputIndex(), true);
                assertTrue(supply + 1e-8 >= demand, target.getName());
            }
        }
    }

    private static RecipeNode machine(String name) {
        return RecipeNode.create(name, 20, 10, GTVoltageTier.LV);
    }

    private static void wire(FlowGraph graph, RecipeNode from, int output, RecipeNode to, int input, boolean junction) {
        String material = "return_" + graph.getConnections().size();
        var id = ResourceLocation.tryParse("test:" + material);
        int out = from.getOutputs().size();
        int in = to.getInputs().size();
        from.addOutput(IngredientStack.fluid(id, material, output));
        to.addInput(IngredientStack.fluid(id, material, input));
        if (junction) {
            var relay = RecipeNode.createReroute(0, 0);
            relay.bindRerouteIngredient(IngredientStack.fluid(id, material, input));
            graph.addNode(relay);
            graph.addConnection(from.getId(), out, relay.getId(), 0);
            graph.addConnection(relay.getId(), 0, to.getId(), in);
        } else {
            graph.addConnection(from.getId(), out, to.getId(), in);
        }
    }
}
