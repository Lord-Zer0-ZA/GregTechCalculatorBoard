package com.gtceu.calcboard.compat.exnihilo;

import com.gtceu.calcboard.api.model.IngredientStack;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.storage.RecipeNodeSerializer;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

class FiredCrucibleTest {
    private final FiredCrucible.Recipes previous = FiredCrucible.recipes;
    private RecipeNode node;

    @BeforeEach
    void setup() {
        var cobble = ResourceLocation.tryParse("minecraft:cobblestone");
        var lava = ResourceLocation.tryParse("minecraft:lava");
        FiredCrucible.recipes = new FiredCrucible.Recipes(20, new TreeMap<>(Map.of(
                "torch", new FiredCrucible.Heat("block.minecraft.torch", 1),
                "lava", new FiredCrucible.Heat("block.minecraft.lava", 3))),
                Map.of(new FiredCrucible.Melt(cobble, lava), 250));
        node = RecipeNode.create(FiredCrucible.CATEGORY, "Fired Melting", 20, 0, GTVoltageTier.ULV);
        node.addInput(IngredientStack.item(cobble, "Cobblestone", 1));
        node.addOutput(IngredientStack.fluid(lava, "Lava", 1000));
    }

    @AfterEach
    void restore() {
        FiredCrucible.recipes = previous;
    }

    @Test
    void heatChangesBothRatesAndSurvivesSaving() {
        FiredCrucible.normalizeImport(node);
        assertEquals(250, node.getOutputs().get(0).getAmount());
        node.getProperties().set(FiredCrucible.SOURCE, "torch");
        assertTrue(node.isOperational());
        assertEquals(250, node.getEffectiveDurationSeconds());
        assertEquals(1.0 / 250, node.getInputSlotRate(0, false));
        assertEquals(1, node.getOutputSlotRate(0, false));
        assertEquals(0, node.getTotalEUt());
        node.getProperties().set(FiredCrucible.SOURCE, "lava");
        assertEquals(250.0 / 3, node.getEffectiveDurationSeconds(), 1e-9);
        assertEquals(3.0 / 250, node.getInputSlotRate(0, false), 1e-9);
        assertEquals(3, node.getOutputSlotRate(0, false), 1e-9);
        var saved = RecipeNodeSerializer.deserialize(RecipeNodeSerializer.serialize(node));
        assertEquals("lava", saved.getProperties().get(FiredCrucible.SOURCE));
        assertEquals(FiredCrucible.CATEGORY, saved.getRecipeCategoryId());
        assertEquals(250, saved.getOutputs().get(0).getAmount());
        assertTrue(saved.isOperational());
        assertEquals(3, saved.getOutputSlotRate(0, false), 1e-9);
    }

    @Test
    void missingAndUnheatedHaveNoThroughput() {
        FiredCrucible.normalizeImport(node);
        for (String id : new String[]{"", "removed", FiredCrucible.UNHEATED}) {
            node.getProperties().set(FiredCrucible.SOURCE, id);
            assertEquals(!id.equals(FiredCrucible.UNHEATED), FiredCrucible.unknownRate(node));
            assertFalse(node.isOperational());
            assertEquals(0, node.getNominalCyclesPerSecond());
            assertEquals(0, node.getOutputSlotRate(0, true));
            assertEquals(0, node.getTotalEUt());
        }
        assertEquals(FiredCrucible.UNHEATED, FiredCrucible.cycle("", -1));
        assertEquals("lava", FiredCrucible.cycle(FiredCrucible.UNHEATED, 1));
    }

    @Test
    void cyclesOncePerLabelAndHeatIncludingSavedWallTorches() {
        var sources = new TreeMap<>(FiredCrucible.recipes.sources());
        sources.put("wall_torch", sources.get("torch"));
        sources.put("redstone_torch", new FiredCrucible.Heat("block.minecraft.redstone_torch", 1));
        sources.put("redstone_wall_torch", sources.get("redstone_torch"));
        sources.put("strong_torch", new FiredCrucible.Heat("block.minecraft.torch", 2));
        FiredCrucible.recipes = new FiredCrucible.Recipes(20, sources, FiredCrucible.recipes.yields());
        assertEquals("strong_torch", FiredCrucible.cycle("redstone_torch", 1));
        assertEquals("lava", FiredCrucible.cycle("redstone_wall_torch", -1));
        assertEquals("torch", FiredCrucible.cycle("strong_torch", 1));
        assertEquals(FiredCrucible.UNHEATED, FiredCrucible.cycle("torch", 1));
        assertEquals("strong_torch", FiredCrucible.cycle("wall_torch", -1));
        assertEquals("torch", FiredCrucible.cycle(FiredCrucible.UNHEATED, -1));
    }

    @Test
    void ignoresWoodenMeltingAndRejectsOldBucketDisplay() {
        node.getProperties().set(FiredCrucible.SOURCE, "torch");
        assertFalse(node.isOperational());
        node.setRecipeCategoryId(ResourceLocation.tryParse("exnihilosequentia:melting"));
        FiredCrucible.normalizeImport(node);
        assertEquals(1000, node.getOutputs().get(0).getAmount());
        assertTrue(node.isOperational());
    }
}
