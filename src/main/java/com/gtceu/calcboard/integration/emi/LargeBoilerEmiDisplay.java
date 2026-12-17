package com.gtceu.calcboard.integration.emi;

import com.gtceu.calcboard.compat.gtceu.physics.GTBoilerPhysics;
import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.stack.EmiIngredient;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.widget.WidgetHolder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.List;

public final class LargeBoilerEmiDisplay {
    private static final ResourceLocation STEAM = ResourceLocation.tryParse("gtceu:steam");

    private LargeBoilerEmiDisplay() {}

    public static void addFluids(EmiRecipe recipe, WidgetHolder widgets) {
        if (!isSolidFuelDisplay(recipe) || widgets.getWidth() != 150) return;

        // shortcut: the standard GT two-input/one-output layout, use tank bounds if custom layouts need support.
        addFluidIcon(widgets, EmiStack.of(Fluids.WATER), 33, 22);
        var steam = ForgeRegistries.FLUIDS.getValue(STEAM);
        if (steam != null && steam != Fluids.EMPTY) {
            addFluidIcon(widgets, EmiStack.of(steam), 99, 13);
        }
    }

    static boolean isSolidFuelDisplay(EmiRecipe recipe) {
        if (!GTBoilerPhysics.LARGE_BOILER_RECIPE.equals(recipe.getCategory().getId())
                || recipe.getOutputs().stream().anyMatch(stack -> !stack.isEmpty())) {
            return false;
        }
        List<EmiStack> fuel = recipe.getInputs().stream().flatMap(ingredient -> ingredient.getEmiStacks().stream())
                .filter(stack -> !stack.isEmpty()).toList();
        return !fuel.isEmpty() && fuel.stream().allMatch(stack -> stack.getKey() instanceof Item);
    }

    private static void addFluidIcon(WidgetHolder widgets, EmiStack fluid, int slotX, int slotY) {
        widgets.addDrawable(slotX + 1, slotY + 1, 16, 16,
                (graphics, mouseX, mouseY, delta) -> fluid.render(graphics, 0, 0, delta, EmiIngredient.RENDER_ICON));
        widgets.addTooltipText(List.of(fluid.getName()), slotX, slotY, 18, 18);
    }
}
