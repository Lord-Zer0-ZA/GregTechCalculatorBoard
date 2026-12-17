package com.gtceu.calcboard.integration.emi.mixin;

import com.gtceu.calcboard.integration.emi.LargeBoilerEmiDisplay;
import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.widget.WidgetHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.gregtechceu.gtceu.integration.emi.recipe.GTEmiRecipe", remap = false)
abstract class LargeBoilerEmiRecipeMixin {
    @Inject(method = "addWidgets(Ldev/emi/emi/api/widget/WidgetHolder;)V", at = @At("RETURN"), require = 0, remap = false)
    private void gtcalcboardShowBoilerFluids(WidgetHolder widgets, CallbackInfo callback) {
        LargeBoilerEmiDisplay.addFluids((EmiRecipe) this, widgets);
    }
}
