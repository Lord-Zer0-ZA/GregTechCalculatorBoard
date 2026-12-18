package com.gtceu.calcboard.integration.emi;

import com.gtceu.calcboard.api.model.IngredientStack;
import com.gtceu.calcboard.compat.gtceu.GTCEuRecipeHandler;
import com.gtceu.calcboard.testutil.MinecraftBootstrapExtension;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ExtendWith(MinecraftBootstrapExtension.class)
public class GTCEuChanceImportTest {

    private static final double EPSILON = 1e-12;

    public record ScaledContent(ItemStack content, int chance, int maxChance, int tierChanceBoost) {}

    public record LegacyContent(ItemStack content, int chance, int tierChanceBoost) {}

    public record FractionalContent(ItemStack content, double chance, double tierChanceBoost) {}

    private static final class RecipeFixture {
        // GTCEuIngredientParser reads this fixture field through reflection.
        @SuppressWarnings("unused")
        public final Map<String, List<Object>> outputs;

        private RecipeFixture(Object content) {
            outputs = Map.of("gtceu:item", List.of(content));
        }
    }

    @Test
    void onePointChanceAndBoostUseTheDefaultScale() {
        assertImportedChance(new ScaledContent(new ItemStack(Items.IRON_NUGGET, 2), 1, 10000, 1),
                0.0001, 0.0001);
    }

    @Test
    void chanceAndSignedBoostUseTheCustomScale() {
        assertImportedChance(new ScaledContent(new ItemStack(Items.IRON_NUGGET, 2), 20, 100, -1),
                0.2, -0.01);
    }

    @Test
    void zeroAndMaximumMapToImpossibleAndGuaranteed() {
        ItemStack output = new ItemStack(Items.IRON_NUGGET, 2);
        assertImportedChance(new ScaledContent(output, 0, 100, 0), 0, 0);
        assertImportedChance(new ScaledContent(output, 100, 100, 0), 1, 0);
    }

    @Test
    void legacyIntegerContentUsesTheDefaultScale() {
        assertImportedChance(new LegacyContent(new ItemStack(Items.IRON_NUGGET, 2), 1, -1),
                0.0001, -0.0001);
    }

    @Test
    void fractionalContentWithoutAMaximumKeepsItsProbabilities() {
        assertImportedChance(new FractionalContent(new ItemStack(Items.IRON_NUGGET, 2), 1.0, 0.05),
                1.0, 0.05);
    }

    @Test
    void nearGuaranteedChanceAndSmallBoostSurviveSaveRoundTrip() {
        RecipeFixture recipe = new RecipeFixture(
                new ScaledContent(new ItemStack(Items.IRON_NUGGET, 2), 999_999, 1_000_000, -1));
        IngredientStack parsed = GTCEuRecipeHandler.extractGTRecipeContents(recipe, "outputs").get(0);
        IngredientStack reloaded = IngredientStack.deserializeNBT(parsed.serializeNBT());

        assertEquals(0.999999, reloaded.getChance(), EPSILON);
        assertEquals(-0.000001, reloaded.getTierChanceBoost(), EPSILON);
    }

    private static void assertImportedChance(Object content, double chance, double boost) {
        RecipeFixture recipe = new RecipeFixture(content);
        IngredientStack parsed = GTCEuRecipeHandler.extractGTRecipeContents(recipe, "outputs").get(0);
        assertEquals(chance, parsed.getChance(), EPSILON, "Shared GTCEu import chance");
        assertEquals(boost, parsed.getTierChanceBoost(), EPSILON, "Shared GTCEu import boost");

        List<EmiSlotChanceExtractor.SlotChance> slots = EmiSlotChanceExtractor.extractGTFallbackSlotChances(recipe, "outputs");
        assertEquals(1, slots.size());
        IngredientStack emi = IngredientStack.item(parsed.getId(), "Iron Nugget", 2);
        EmiSlotChanceExtractor.applySlotChance(emi, 0, slots, new boolean[slots.size()]);
        assertEquals(chance, emi.getChance(), EPSILON, "EMI fallback chance");
        assertEquals(boost, emi.getTierChanceBoost(), EPSILON, "EMI fallback boost");

        double expectedAmount = 2 * Math.max(0.0, Math.min(1.0, chance + boost));
        assertEquals(expectedAmount, parsed.getExpectedAmount(1), EPSILON);
        assertEquals(expectedAmount, emi.getExpectedAmount(1), EPSILON);
    }
}
