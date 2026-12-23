package com.gtceu.calcboard.compat.create;

import com.gtceu.calcboard.api.model.CompoundRecipeBuilder;
import com.gtceu.calcboard.api.model.IngredientStack;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraftforge.registries.ForgeRegistries;

import java.lang.reflect.Method;
import java.util.*;

/**
 * Deterministic API reflection extractor for Create Sequenced Assembly Recipes.
 * Interfaces directly with {@code com.simibubi.create.content.processing.sequenced.SequencedAssemblyRecipe}.
 */
public final class CreateSequencedRecipeExtractor {

    private static final String SEQUENCED_RECIPE_CLASS = "com.simibubi.create.content.processing.sequenced.SequencedAssemblyRecipe";

    private CreateSequencedRecipeExtractor() {}

    public static boolean isSequencedRecipe(Object backingRecipe) {
        if (backingRecipe == null) return false;
        try {
            Class<?> clazz = Class.forName(SEQUENCED_RECIPE_CLASS);
            return clazz.isInstance(backingRecipe);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static ItemStack getAssemblyResult(Object backingRecipe) throws ReflectiveOperationException {
        if (backingRecipe instanceof Recipe<?> recipe) {
            return recipe.getResultItem(RegistryAccess.EMPTY);
        }
        // Older Create versions exposed a no-argument result method.
        Object result = backingRecipe.getClass().getMethod("getResultItem").invoke(backingRecipe);
        return result instanceof ItemStack stack ? stack : ItemStack.EMPTY;
    }

    private record WeightedResult(ItemStack stack, double weight) {}

    private static List<IngredientStack> getAssemblyOutputs(Object recipe) throws ReflectiveOperationException {
        List<?> pool;
        try {
            pool = (List<?>) recipe.getClass().getField("resultPool").get(recipe);
        } catch (NoSuchFieldException legacyRecipe) {
            pool = List.of();
        }
        if (pool.isEmpty()) {
            ItemStack result = getAssemblyResult(recipe);
            return result.isEmpty() ? List.of() : List.of(output(result, 1.0));
        }

        // Create rolls once across the pool. ProcessingOutput chances here are relative weights.
        List<WeightedResult> results = new ArrayList<>();
        double totalWeight = 0;
        for (Object entry : pool) {
            double weight = ((Number) entry.getClass().getMethod("getChance").invoke(entry)).doubleValue();
            if (!Double.isFinite(weight) || weight <= 0) continue;
            totalWeight += weight;
            ItemStack stack = (ItemStack) entry.getClass().getMethod("getStack").invoke(entry);
            if (!stack.isEmpty()) results.add(new WeightedResult(stack, weight));
        }

        List<IngredientStack> outputs = new ArrayList<>(results.size());
        for (WeightedResult result : results) {
            outputs.add(output(result.stack(), result.weight() / totalWeight));
        }
        return outputs;
    }

    private static IngredientStack output(ItemStack stack, double chance) {
        return IngredientStack.item(stack.getItemHolder().unwrapKey().orElseThrow().location(),
                stack.getHoverName().getString(), stack.getCount(), chance);
    }

    public static CompoundRecipeBuilder.CompoundCluster buildCompoundCluster(
            Object backingRecipe,
            String defaultMachineName,
            ResourceLocation defaultMachineIcon,
            GTVoltageTier tier,
            double startX,
            double startY
    ) {
        if (!isSequencedRecipe(backingRecipe)) return null;

        try {
            Class<?> seqClass = Class.forName(SEQUENCED_RECIPE_CLASS);

            int loops = 1;
            try {
                Method getLoopsMethod = seqClass.getMethod("getLoops");
                Object loopsObj = getLoopsMethod.invoke(backingRecipe);
                if (loopsObj instanceof Number num && num.intValue() > 0) {
                    loops = num.intValue();
                }
            } catch (Throwable ignored) {}

            Method getSequenceMethod = seqClass.getMethod("getSequence");
            Object sequenceObj = getSequenceMethod.invoke(backingRecipe);
            if (!(sequenceObj instanceof List<?> rawSteps) || rawSteps.isEmpty()) {
                return null;
            }

            Ingredient baseIngredient = null;
            try {
                Method getIngredientMethod = seqClass.getMethod("getIngredient");
                Object ingObj = getIngredientMethod.invoke(backingRecipe);
                if (ingObj instanceof Ingredient ing) {
                    baseIngredient = ing;
                }
            } catch (Throwable ignored) {}

            List<IngredientStack> finalOutputs = getAssemblyOutputs(backingRecipe);

            List<CompoundRecipeBuilder.LayerSpec> layers = new ArrayList<>();
            double totalDurationTicks = 0.0;
            double baseSU = 128.0;

            int globalStepNumber = 1;
            for (int loop = 0; loop < loops; loop++) {
                for (int step = 0; step < rawSteps.size(); step++) {
                    Object stepObj = rawSteps.get(step);
                    if (stepObj == null) continue;

                    Object subRecipe = null;
                    try {
                        Method getRecipeMethod = stepObj.getClass().getMethod("getRecipe");
                        subRecipe = getRecipeMethod.invoke(stepObj);
                    } catch (Throwable ignored) {
                        subRecipe = stepObj;
                    }

                    if (subRecipe == null) continue;

                    List<IngredientStack> stepInputs = new ArrayList<>();
                    List<IngredientStack> stepOutputs = new ArrayList<>();

                    if (globalStepNumber == 1 && baseIngredient != null && baseIngredient.getItems().length > 0) {
                        ItemStack firstStack = baseIngredient.getItems()[0];
                        ResourceLocation itemId = ForgeRegistries.ITEMS.getKey(firstStack.getItem());
                        String name = firstStack.getHoverName().getString();
                        stepInputs.add(IngredientStack.item(itemId, name, firstStack.getCount() > 0 ? firstStack.getCount() : 1));
                    }

                    extractSubRecipeInputs(subRecipe, stepInputs);

                    int stepDuration = 20;
                    try {
                        Method durMethod = subRecipe.getClass().getMethod("getProcessingDuration");
                        Object durObj = durMethod.invoke(subRecipe);
                        if (durObj instanceof Number num && num.intValue() > 0) {
                            stepDuration = num.intValue();
                        }
                    } catch (Throwable ignored) {}

                    totalDurationTicks += stepDuration;

                    String stepTitle = "Step " + globalStepNumber;
                    if (loops > 1) {
                        stepTitle += " (Loop " + (loop + 1) + "/" + loops + ")";
                    }

                    boolean isLastStep = loop == loops - 1 && step == rawSteps.size() - 1;
                    if (isLastStep) {
                        stepOutputs.addAll(finalOutputs);
                    }

                    ResourceLocation stepMachineIcon = extractStepMachineIcon(subRecipe);

                    layers.add(new CompoundRecipeBuilder.LayerSpec(
                            stepTitle,
                            stepMachineIcon,
                            stepDuration,
                            baseSU,
                            stepInputs,
                            stepOutputs
                    ));

                    globalStepNumber++;
                }
            }

            if (layers.isEmpty()) return null;

            return CompoundRecipeBuilder.build(
                    defaultMachineName != null ? defaultMachineName : "Sequenced Assembly",
                    defaultMachineIcon != null ? defaultMachineIcon : ResourceLocation.tryParse("create:sequenced_assembly"),
                    totalDurationTicks,
                    baseSU,
                    tier != null ? tier : GTVoltageTier.ULV,
                    layers,
                    startX,
                    startY
            );

        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void extractSubRecipeInputs(Object subRecipe, List<IngredientStack> collector) {
        if (subRecipe == null || collector == null) return;
        extractItemIngredients(subRecipe, collector);
        extractFluidIngredients(subRecipe, collector);
    }

    private static void extractItemIngredients(Object subRecipe, List<IngredientStack> collector) {
        try {
            Method getIngredientsMethod = subRecipe.getClass().getMethod("getIngredients");
            Object ingListObj = getIngredientsMethod.invoke(subRecipe);
            if (ingListObj instanceof List<?> ingList) {
                for (int i = 1; i < ingList.size(); i++) {
                    collectItemIngredient(ingList.get(i), collector);
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void collectItemIngredient(Object itemIng, List<IngredientStack> collector) {
        if (!(itemIng instanceof Ingredient ing) || ing.getItems().length == 0) return;
        ItemStack st = ing.getItems()[0];
        if (st.isEmpty()) return;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(st.getItem());
        collector.add(IngredientStack.item(id, st.getHoverName().getString(), st.getCount() > 0 ? st.getCount() : 1));
    }

    private static void extractFluidIngredients(Object subRecipe, List<IngredientStack> collector) {
        try {
            Method getFluidIngredientsMethod = subRecipe.getClass().getMethod("getFluidIngredients");
            Object fluidListObj = getFluidIngredientsMethod.invoke(subRecipe);
            if (fluidListObj instanceof List<?> fluidList) {
                for (Object fIng : fluidList) {
                    collectFluidIngredient(fIng, collector);
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void collectFluidIngredient(Object fIng, List<IngredientStack> collector) {
        if (fIng == null) return;
        try {
            long amount = readFluidAmount(fIng);
            ResourceLocation fluidId = extractFluidId(fIng);
            if (fluidId != null) {
                collector.add(IngredientStack.fluid(fluidId, fluidId.getPath(), amount));
            }
        } catch (Throwable ignored) {}
    }

    private static long readFluidAmount(Object fIng) {
        try {
            Method getRequiredAmount = fIng.getClass().getMethod("getRequiredAmount");
            Object amtObj = getRequiredAmount.invoke(fIng);
            return (amtObj instanceof Number n) ? n.longValue() : 1000L;
        } catch (Throwable ignored) {
            return 1000L;
        }
    }

    private static ResourceLocation extractFluidId(Object fIng) {
        try {
            Method getMatchingFluids = fIng.getClass().getMethod("getMatchingFluidStacks");
            Object mFluids = getMatchingFluids.invoke(fIng);
            if (!(mFluids instanceof List<?> fStacks) || fStacks.isEmpty()) return null;
            Object fStack = fStacks.get(0);
            Method getFluidMethod = fStack.getClass().getMethod("getFluid");
            Object fluidObj = getFluidMethod.invoke(fStack);
            if (fluidObj instanceof net.minecraft.world.level.material.Fluid fluid) {
                return ForgeRegistries.FLUIDS.getKey(fluid);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static final Map<ResourceLocation, ResourceLocation> SEQUENCED_STEP_MACHINES = Map.of(
            ResourceLocation.tryParse("create:deploying"), ResourceLocation.tryParse("create:deployer"),
            ResourceLocation.tryParse("create:filling"), ResourceLocation.tryParse("create:spout"),
            ResourceLocation.tryParse("create:pressing"), ResourceLocation.tryParse("create:mechanical_press"),
            ResourceLocation.tryParse("create:cutting"), ResourceLocation.tryParse("create:mechanical_saw")
    );

    private static final Map<String, ResourceLocation> STEP_CLASS_SIMPLE_NAME_MACHINES = Map.of(
            "DeployerApplicationRecipe", ResourceLocation.tryParse("create:deployer"),
            "FillingRecipe", ResourceLocation.tryParse("create:spout"),
            "PressingRecipe", ResourceLocation.tryParse("create:mechanical_press"),
            "CuttingRecipe", ResourceLocation.tryParse("create:mechanical_saw")
    );

    private static final ResourceLocation DEFAULT_STEP_MACHINE = ResourceLocation.tryParse("create:deployer");

    @SuppressWarnings("deprecation")
    public static ResourceLocation extractStepMachineIcon(Object subRecipe) {
        if (subRecipe == null) return null;

        String simpleName = subRecipe.getClass().getSimpleName();
        ResourceLocation classMatch = STEP_CLASS_SIMPLE_NAME_MACHINES.get(simpleName);
        if (classMatch != null) {
            return classMatch;
        }

        try {
            Method getSerializerM = subRecipe.getClass().getMethod("getSerializer");
            Object ser = getSerializerM.invoke(subRecipe);
            if (ser instanceof net.minecraft.world.item.crafting.RecipeSerializer<?> serializer) {
                ResourceLocation sId = null;
                if (ForgeRegistries.RECIPE_SERIALIZERS != null) {
                    sId = ForgeRegistries.RECIPE_SERIALIZERS.getKey(serializer);
                }
                if (sId == null && BuiltInRegistries.RECIPE_SERIALIZER != null) {
                    sId = BuiltInRegistries.RECIPE_SERIALIZER.getKey(serializer);
                }
                if (sId != null) {
                    ResourceLocation mapped = SEQUENCED_STEP_MACHINES.get(sId);
                    if (mapped != null) {
                        return mapped;
                    }
                }
            }
        } catch (Throwable ignored) {}

        return DEFAULT_STEP_MACHINE;
    }
}
