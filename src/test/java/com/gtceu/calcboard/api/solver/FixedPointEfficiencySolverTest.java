package com.gtceu.calcboard.api.solver;

import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.api.model.IngredientStack;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
