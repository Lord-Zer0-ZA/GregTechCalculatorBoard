package com.gtceu.calcboard.compat.create;

import com.gtceu.calcboard.api.model.IngredientStack;
import com.gtceu.calcboard.testutil.MinecraftBootstrapExtension;
import com.simibubi.create.content.processing.recipe.ProcessingOutput;
import com.simibubi.create.content.processing.sequenced.SequencedAssemblyRecipe;
import com.simibubi.create.content.processing.sequenced.SequencedAssemblyRecipeSerializer;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MinecraftBootstrapExtension.class)
class CreateSequencedRecipeExtractorTest {

    @Test
    void importsPrecisionMechanismWeightsOnlyOnFinalLayer() throws Throwable {
        // Vanilla stand-ins for the nine outcomes in Create 6.0.8's precision_mechanism.json.
        var items = List.of(Items.COMPASS, Items.GOLD_INGOT, Items.STONE, Items.OAK_PLANKS,
                Items.GOLD_NUGGET, Items.STICK, Items.RAW_GOLD, Items.IRON_INGOT, Items.CLOCK);
        int[] weights = {120, 8, 8, 5, 3, 2, 2, 1, 1};
        var recipe = assembly();
        for (int i = 0; i < weights.length; i++) {
            recipe.resultPool.add(result(items.get(i).getDefaultInstance(), weights[i]));
        }

        var results = finalOutputs(recipe);
        assertEquals(weights.length, results.size());
        assertEquals(0.8, results.get(0).getExpectedAmount(), 1e-12);
        for (int i = 0; i < weights.length; i++) {
            assertEquals(items.get(i).getDefaultInstance().getItemHolder().unwrapKey().orElseThrow().location(),
                    results.get(i).getId());
            assertEquals(weights[i] / 150.0, results.get(i).getChance(), 1e-12);
        }
    }

    @Test
    void singleWeightedResultIsGuaranteedAndPreservesCount() throws Throwable {
        var recipe = assembly();
        recipe.resultPool.add(result(new ItemStack(Items.COPPER_INGOT, 2), 0.25f));
        var results = finalOutputs(recipe);
        assertEquals(1, results.size());
        assertEquals(1.0, results.get(0).getChance());
        assertEquals(2.0, results.get(0).getExpectedAmount());
    }

    private static ProcessingOutput result(ItemStack stack, float weight) throws Throwable {
        // The other constructor references Catnip's Pair, absent from the test classpath.
        return (ProcessingOutput) MethodHandles.lookup().findConstructor(ProcessingOutput.class,
                MethodType.methodType(void.class, ItemStack.class, float.class)).invokeExact(stack, weight);
    }

    private static SequencedAssemblyRecipe assembly() {
        return new SequencedAssemblyRecipe(ResourceLocation.parse("gtcalcboard:assembly_test"),
                new SequencedAssemblyRecipeSerializer()) {
            // Opaque steps avoid loading Create's machine registries in headless tests.
            @Override
            @SuppressWarnings({"rawtypes", "unchecked"})
            public List getSequence() {
                Object deploy = new Object();
                return List.of(deploy, deploy, deploy);
            }

            @Override
            public int getLoops() { return 5; }
        };
    }

    private static List<IngredientStack> finalOutputs(SequencedAssemblyRecipe recipe) {
        var cluster = CreateSequencedRecipeExtractor.buildCompoundCluster(recipe, null, null, null, 0, 0);
        assertNotNull(cluster);
        assertEquals(15, cluster.nodes().size());
        for (int i = 0; i < 14; i++) {
            assertTrue(cluster.nodes().get(i).getOutputs().isEmpty());
        }
        return cluster.nodes().get(14).getOutputs();
    }

    @Test
    void readsResultFromCreateRecipesThatRequireRegistryAccess() throws ReflectiveOperationException {
        var recipe = new SequencedAssemblyRecipe(
                ResourceLocation.parse("gtcalcboard:assembly_test"),
                new SequencedAssemblyRecipeSerializer()) {
            @Override
            public ItemStack getResultItem(RegistryAccess registries) {
                assertSame(RegistryAccess.EMPTY, registries);
                return new ItemStack(Items.COPPER_INGOT, 2);
            }
        };

        ItemStack result = CreateSequencedRecipeExtractor.getAssemblyResult(recipe);

        assertSame(Items.COPPER_INGOT, result.getItem());
        assertEquals(2, result.getCount());
    }
}
