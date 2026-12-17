package com.gtceu.calcboard.compat.create;

import com.gtceu.calcboard.testutil.MinecraftBootstrapExtension;
import com.simibubi.create.content.processing.sequenced.SequencedAssemblyRecipe;
import com.simibubi.create.content.processing.sequenced.SequencedAssemblyRecipeSerializer;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

@ExtendWith(MinecraftBootstrapExtension.class)
class CreateSequencedRecipeExtractorTest {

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
