package com.gtceu.calcboard.integration.jei;

import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nonnull;

@JeiPlugin
public class CalcBoardJeiPlugin implements IModPlugin {

    public static final @javax.annotation.Nonnull ResourceLocation PLUGIN_UID = ResourceLocation.parse("gtcalcboard:jei_plugin");

    @Override
    public ResourceLocation getPluginUid() {
        return PLUGIN_UID;
    }

    @Override
    public void onRuntimeAvailable(@Nonnull IJeiRuntime jeiRuntime) {
        JeiRecipeViewerAdapter.setJeiRuntime(jeiRuntime);
        com.gtceu.calcboard.api.catalog.CategoryCapabilityMatrix.getInstance().bake(jeiRuntime);
    }
}
