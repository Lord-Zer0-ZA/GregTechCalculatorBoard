package com.gtceu.calcboard.integration.emi;

import com.gtceu.calcboard.compat.gtceu.physics.GTBoilerPhysics;
import com.gtceu.calcboard.testutil.MinecraftBootstrapExtension;
import dev.emi.emi.api.recipe.BasicEmiRecipe;
import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.recipe.EmiRecipeCategory;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.widget.WidgetHolder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(MinecraftBootstrapExtension.class)
class LargeBoilerEmiDisplayTest {
    @Test
    void onlyDecoratesLargeBoilerFuelEntriesWithEmptyFluidSlots() {
        ResourceLocation largeBoiler = GTBoilerPhysics.LARGE_BOILER_RECIPE;
        EmiStack coal = EmiStack.of(Items.COAL);
        EmiStack water = EmiStack.of(Fluids.WATER);

        assertTrue(LargeBoilerEmiDisplay.isSolidFuelDisplay(recipe(largeBoiler, coal, EmiStack.EMPTY)));
        assertFalse(LargeBoilerEmiDisplay.isSolidFuelDisplay(recipe(largeBoiler, coal, water)));
        assertFalse(LargeBoilerEmiDisplay.isSolidFuelDisplay(recipe(largeBoiler, water, EmiStack.EMPTY)));
        assertFalse(LargeBoilerEmiDisplay.isSolidFuelDisplay(recipe(GTBoilerPhysics.STEAM_BOILER_RECIPE, coal, EmiStack.EMPTY)));
    }

    private static EmiRecipe recipe(ResourceLocation categoryId, EmiStack fuel, EmiStack output) {
        return new BasicEmiRecipe(new EmiRecipeCategory(categoryId, null), categoryId, 150, 59) {
            {
                inputs.add(fuel);
                outputs.add(output);
            }

            @Override
            public void addWidgets(WidgetHolder widgets) {}
        };
    }
}
