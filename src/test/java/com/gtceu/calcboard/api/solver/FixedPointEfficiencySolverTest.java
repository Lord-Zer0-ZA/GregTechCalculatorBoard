package com.gtceu.calcboard.api.solver;

import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.api.model.IngredientStack;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.type.FlowSplitMode;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FixedPointEfficiencySolverTest {
    @Test
    void smallDemandIsSharedBetweenSuppliers() {
        assertAll(
                () -> checkSharedDemand(0.000098, false),
                () -> checkSharedDemand(0.000100, false),
                () -> checkSharedDemand(0.000102, false),
                () -> checkSharedDemand(0.000098, true),
                () -> checkSharedDemand(0.000100, true),
                () -> checkSharedDemand(0.000102, true));
    }

    private static void checkSharedDemand(double demand, boolean junction) {
        var graph = new FlowGraph();
        var consumer = machine("Consumer");
        var water = ResourceLocation.tryParse("minecraft:water");
        consumer.addInput(IngredientStack.fluid(water, "Water", demand));
        graph.addNode(consumer);
        var target = consumer;
        if (junction) {
            target = RecipeNode.createReroute(0, 0);
            target.bindRerouteIngredient(consumer.getInputs().get(0).copy());
            graph.addNode(target);
            graph.addConnection(target.getId(), 0, consumer.getId(), 0);
        }
        var suppliers = new RecipeNode[]{machine("First"), machine("Second")};
        for (var supplier : suppliers) {
            supplier.addOutput(IngredientStack.fluid(water, "Water", demand / 2));
            graph.addNode(supplier);
            graph.addConnection(supplier.getId(), 0, target.getId(), 0);
        }
        graph.computeNodeEfficiencies();

        assertEquals(1.0, consumer.getEfficiency(), 1e-9);
        for (var supplier : suppliers) {
            var stats = graph.getOutputPortStats(supplier, 0);
            assertEquals(demand / 2, stats.connectedRate(), 1e-12, "junction=" + junction);
            assertTrue(stats.isBalanced());
        }
    }

    @Test
    void smallPositiveRatesStillLimitEfficiency() {
        for (double supply : new double[]{1, 0.001, 0.0001, 0.000005, 0.0000005}) {
            FlowGraph graph = new FlowGraph();
            var producer = RecipeNode.create("Source", 20, 10, GTVoltageTier.LV);
            var consumer = RecipeNode.create("Consumer", 20, 10, GTVoltageTier.LV);
            producer.setMachineCount(supply);
            consumer.setMachineCount(supply);
            graph.addNode(producer);
            graph.addNode(consumer);
            wire(graph, producer, 1, consumer, 2, false);
            graph.computeNodeEfficiencies();
            assertEquals(0.5, consumer.getEfficiency(), 1e-9, "supply " + supply);
            var stats = graph.getInputPortStats(consumer, 0);
            assertEquals(50.0, stats.getPercent(), 1e-9, "supply " + supply);
            assertFalse(stats.isBalanced());
            assertTrue(stats.isNominalDeficit());
            assertTrue(stats.isInputDeficit());
            assertFalse(stats.isInputSurplus());
            assertFalse(stats.isUpstreamThrottled());
        }
    }

    @Test
    void tinyPortsDistinguishThrottlingAndOutputImbalance() {
        var throttled = new FlowGraphSolver.PortFlowStats(1e-5, 5e-6, 1, true, 2e-6, true);
        assertTrue(throttled.isUpstreamThrottled());
        assertTrue(throttled.isInputSurplus());
        assertFalse(throttled.isInputDeficit());
        assertTrue(throttled.isOutputSurplus());
        assertTrue(new FlowGraphSolver.PortFlowStats(5e-6, 1e-5, 1, true).isOutputDeficit());
        assertTrue(new FlowGraphSolver.PortFlowStats(1e-5, Math.nextUp(1e-5), 1, true).isBalanced());
    }

    @Test
    void zeroDemandDoesNotLimitEfficiency() {
        FlowGraph graph = new FlowGraph();
        var producer = machine("Source");
        var consumer = machine("Consumer");
        graph.addNode(producer);
        graph.addNode(consumer);
        wire(graph, producer, 0, consumer, 0, false);
        graph.computeNodeEfficiencies();
        assertEquals(0.0, consumer.getInputSlotRate(0, false));
        assertEquals(1.0, consumer.getEfficiency());
        var stats = graph.getInputPortStats(consumer, 0);
        assertEquals(100.0, stats.getPercent());
        assertTrue(stats.isBalanced());
        assertFalse(stats.isInputDeficit());
    }

    @Test
    void tinySplitsRespectDemandWeightsAndPriority() {
        FlowGraph graph = new FlowGraph();
        var junction = RecipeNode.createReroute(0, 0);
        var first = machine("First");
        var second = machine("Second");
        graph.addNode(junction);
        graph.addNode(first);
        graph.addNode(second);
        var iron = ResourceLocation.tryParse("minecraft:iron_ingot");
        junction.bindRerouteIngredient(IngredientStack.item(iron, "Iron", 1));
        first.addInput(IngredientStack.item(iron, "Iron", 1));
        second.addInput(IngredientStack.item(iron, "Iron", 3));
        var a = new FlowGraph.ConnectionEdge(junction.getId(), 0, first.getId(), 0, 0, 0, 3);
        var b = new FlowGraph.ConnectionEdge(junction.getId(), 0, second.getId(), 0, 0, 0, 1);
        graph.addConnection(a);
        graph.addConnection(b);
        for (double scale : new double[]{1, 1e-7}) {
            var efficiencies = Map.of(first.getId(), scale, second.getId(), scale);
            for (var mode : FlowSplitMode.values()) {
                junction.setJunctionSplitMode(mode);
                var rates = FlowEdgeAllocator.calculateOutgoingEdgeAllocations(graph, junction, 0, scale, efficiencies);
                double share = switch (mode) {
                    case PROPORTIONAL -> 0.25;
                    case EQUAL -> 0.5;
                    case WEIGHTED -> 0.75;
                };
                assertEquals(share, rates.getOrDefault(a, 0.0) / scale, 1e-9);
                assertEquals(1 - share, rates.getOrDefault(b, 0.0) / scale, 1e-9);
            }
        }
        graph.setConnectionPriority(junction.getId(), 0, first.getId(), 0, 1);
        var rates = FlowEdgeAllocator.calculateOutgoingEdgeAllocations(graph, junction, 0, 1e-7);
        assertEquals(0.0, rates.get(b), 1e-15);
        assertEquals(1e-7, rates.values().stream().mapToDouble(rate -> rate).sum(), 1e-15);
    }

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
