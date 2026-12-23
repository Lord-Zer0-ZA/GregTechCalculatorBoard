package com.gtceu.calcboard.compat.exnihilo;

import com.gtceu.calcboard.GregTechCalcBoard;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.model.RecipeSpec;
import com.gtceu.calcboard.api.property.NodeProperties;
import com.gtceu.calcboard.api.property.NodePropertyKey;
import com.gtceu.calcboard.api.spi.IModAdapter;
import com.gtceu.calcboard.api.type.EnergyType;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import com.gtceu.calcboard.api.type.OverclockMode.OverclockResult;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.registries.ForgeRegistries;

import javax.annotation.Nonnull;
import java.util.*;

public final class FiredCrucible implements IModAdapter {
    public static final String MOD = "exnihilosequentia";
    public static final ResourceLocation CATEGORY = ResourceLocation.tryParse(MOD + ":fired_melting");
    public static final NodePropertyKey<String> SOURCE = NodeProperties.register(NodePropertyKey.ofString("crucible_heat_source", ""));
    public static final String UNHEATED = "none";

    public record Heat(@Nonnull String translationKey, int amount) {}
    record Melt(ResourceLocation input, ResourceLocation fluid) {}
    record Recipes(int interval, Map<String, Heat> sources, Map<Melt, Integer> yields) {}
    static volatile Recipes recipes = new Recipes(0, Map.of(), Map.of());

    // Ex Nihilo is optional. Read the synchronized recipes, including pack overrides.
    public static void reload(RecipeManager manager) {
        var heat = ForgeRegistries.RECIPE_TYPES.getValue(ResourceLocation.tryParse(MOD + ":heat"));
        var melting = ForgeRegistries.RECIPE_TYPES.getValue(ResourceLocation.tryParse(MOD + ":melting"));
        if (heat == null || melting == null) return;
        var sources = new TreeMap<String, Heat>();
        var yields = new HashMap<Melt, Integer>();
        int interval = 0;
        try {
            for (var recipe : manager.getRecipes()) {
                if (recipe.getType() == heat) {
                    Block block = (Block) recipe.getClass().getMethod("getInputBlock").invoke(recipe);
                    int amount = (int) recipe.getClass().getMethod("getAmount").invoke(recipe);
                    String id = recipe.getId().toString();
                    if (amount > 0) sources.put(id, new Heat(block.getDescriptionId(), amount));
                    continue;
                }
                if (recipe.getType() != melting) continue;
                Ingredient input = (Ingredient) recipe.getClass().getMethod("getInput").invoke(recipe);
                FluidStack output = (FluidStack) recipe.getClass().getMethod("getResultFluid").invoke(recipe);
                var fluid = ForgeRegistries.FLUIDS.getKey(output.getFluid());
                for (var stack : input.getItems()) {
                    yields.put(new Melt(ForgeRegistries.ITEMS.getKey(stack.getItem()), fluid), output.getAmount());
                }
            }
            interval = (int) Class.forName("novamachina.exnihilosequentia.common.Config")
                    .getMethod("getTicksBetweenMelts").invoke(null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            GregTechCalcBoard.LOGGER.warn("Unable to read Fired Crucible recipes", e);
        }
        recipes = new Recipes(interval, Collections.unmodifiableMap(sources), Map.copyOf(yields));
        GregTechCalcBoard.LOGGER.info("Fired Crucible loaded {} heat sources and {} melting inputs at {} ticks", sources.size(), yields.size(), interval);
    }

    private static int yieldFor(RecipeNode node) {
        if (node.getInputs().isEmpty() || node.getOutputs().size() != 1 || !node.getOutputs().get(0).isFluid()) return 0;
        return recipes.yields.getOrDefault(new Melt(node.getInputs().get(0).getId(), node.getOutputs().get(0).getId()), 0);
    }

    public static void normalizeImport(RecipeNode node) {
        if (!CATEGORY.equals(node.getRecipeCategoryId())) return;
        int amount = yieldFor(node);
        if (amount <= 0 || recipes.interval <= 0) return;
        // JEI lays out alternatives as separate slots and always draws a full bucket.
        var input = node.getInputs().get(0).withAmount(1);
        input.setAlternatives(node.getInputs().stream().flatMap(i -> i.getAlternatives().stream()).toList());
        node.setBaseDurationTicks(recipes.interval);
        node.setBaseSpec(RecipeSpec.of(node.getId(), CATEGORY, recipes.interval, 0, List.of(input),
                List.of(node.getOutputs().get(0).withAmount(amount))));
    }

    public static boolean validYield(RecipeNode node) {
        int amount = yieldFor(node);
        return amount > 0 && node.getInputs().size() == 1 && node.getInputs().get(0).getAmount() == 1
                && node.getOutputs().get(0).getAmount() == amount;
    }

    public static boolean unknownRate(RecipeNode node) {
        return CATEGORY.equals(node.getRecipeCategoryId()) && !UNHEATED.equals(node.getProperties().get(SOURCE))
                && (selected(node) == null || recipes.interval <= 0 || !validYield(node));
    }

    public static Heat selected(RecipeNode node) {
        return recipes.sources.get(node.getProperties().get(SOURCE));
    }

    public static String cycle(String current, int direction) {
        // Wall and standing torches share a label and heat. Keep both IDs valid for saved boards.
        var sources = recipes.sources;
        var choices = new LinkedHashMap<Heat, String>();
        sources.forEach((id, heat) -> choices.putIfAbsent(heat, id));
        var ids = new ArrayList<>(choices.values());
        ids.add(UNHEATED);
        int index = ids.indexOf(choices.getOrDefault(sources.get(current), current));
        if (index < 0 && direction < 0) index = 0;
        return ids.get(Math.floorMod(index + direction, ids.size()));
    }

    @Override public String getModId() { return MOD; }
    @Override public boolean isLoaded() { return true; }
    @Override public boolean handlesCategory(ResourceLocation id) { return CATEGORY.equals(id); }
    @Override public boolean handlesNode(RecipeNode node) { return handlesCategory(node.getRecipeCategoryId()); }
    @Override public EnergyType getEnergyType(RecipeNode node) { return EnergyType.NONE; }

    @Override
    public boolean validateNode(RecipeNode node, List<Component> warnings) {
        if (validYield(node) && recipes.interval > 0 && selected(node) != null) return true;
        if (warnings != null) warnings.add(status(node));
        return false;
    }

    public static Component status(RecipeNode node) {
        if (!validYield(node) || recipes.interval <= 0) return Component.translatable("gui.gtcalcboard.crucible.reimport");
        if (UNHEATED.equals(node.getProperties().get(SOURCE))) return Component.translatable("gui.gtcalcboard.crucible.unheated");
        var heat = selected(node);
        return heat == null ? Component.translatable("gui.gtcalcboard.crucible.select")
                : Component.translatable("gui.gtcalcboard.crucible.source", Component.translatable(heat.translationKey), heat.amount);
    }

    @Override
    public OverclockResult computeOverclock(RecipeNode node, GTVoltageTier tier, boolean generator) {
        var heat = selected(node);
        if (heat == null || recipes.interval <= 0 || !validYield(node)) return new OverclockResult(0, 0, 0, 0);
        // A continuously fed crucible carries excess heat into the next identical item.
        double ticks = node.getOutputs().get(0).getAmount() * recipes.interval / heat.amount;
        return new OverclockResult(ticks, 0, 1, 0);
    }
}
