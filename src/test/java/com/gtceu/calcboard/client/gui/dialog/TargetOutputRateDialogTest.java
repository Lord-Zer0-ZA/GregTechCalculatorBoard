package com.gtceu.calcboard.client.gui.dialog;

import com.gtceu.calcboard.api.model.IngredientStack;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import com.gtceu.calcboard.testutil.MinecraftBootstrapExtension;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ExtendWith(MinecraftBootstrapExtension.class)
class TargetOutputRateDialogTest {

    @Test
    void perMachineRateUsesSelectedSlotsBoostAndEfficiency() {
        RecipeNode node = RecipeNode.create("Centrifuge", 20, 30, GTVoltageTier.LV);
        ResourceLocation nickel = ResourceLocation.tryParse("gtceu:nickel_dust");
        node.addOutput(IngredientStack.item(nickel, "Nickel Dust", 1, 1));
        IngredientStack boosted = IngredientStack.item(nickel, "Nickel Dust", 1, 0.5);
        boosted.setTierChanceBoost(0.05);
        node.addOutput(boosted);
        node.setMachineCount(2.5);

        assertEquals(0.5, TargetOutputRateDialog.calculateSingleOutputRate(node, 1), 1e-9);
        node.setTargetTier(GTVoltageTier.HV);
        assertEquals(4, TargetOutputRateDialog.calculateSingleOutputRate(node, 0), 1e-9);
        assertEquals(2.4, TargetOutputRateDialog.calculateSingleOutputRate(node, 1), 1e-9);
        node.setEfficiency(0.5);
        assertEquals(1.2, TargetOutputRateDialog.calculateSingleOutputRate(node, 1), 1e-9);
    }
}
