package com.gtceu.calcboard.compat.gtceu;

import com.gtceu.calcboard.api.bom.MultiblockStructureCatalog;
import com.gtceu.calcboard.api.bom.MultiblockStructureDef;
import com.gtceu.calcboard.api.bom.MultiblockStructurePart;
import com.gtceu.calcboard.api.bom.PartCategory;
import com.gtceu.calcboard.api.catalog.AddonCategory;
import com.gtceu.calcboard.api.catalog.MachineAddon;
import com.gtceu.calcboard.api.catalog.MultiblockDetector;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.type.GTVoltageTier;
import com.gtceu.calcboard.api.spi.ModAdapterRegistry;
import com.gtceu.calcboard.client.gui.compat.gtceu.GTCEuMachineDialogHeaderHandler;
import com.gtceu.calcboard.client.gui.compat.gtceu.GTCEuMachineDialogState;
import com.gtceu.calcboard.compat.gtceu.addon.GTEnergyHatchAddon;
import com.gtceu.calcboard.compat.gtceu.helper.GTCEuBOMHelper;
import com.gtceu.calcboard.compat.gtceu.handler.GTEnergyHatchCalculator;
import com.gtceu.calcboard.compat.gtceu.handler.GTAddonLifecycleHandler;
import com.gtceu.calcboard.compat.gtceu.handler.GTAddonCompatibilityHandler;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class GTTurbineDetectionTest {

    @BeforeAll
    public static void setup() {
        ModAdapterRegistry.init();
        com.gtceu.calcboard.api.catalog.CategoryCapabilityMatrix.getInstance().reset();
        MultiblockDetector.reinitialize();
        com.gtceu.calcboard.testutil.TestMultiblockFixtures.initTestEnvironmentDefaults();
    }

    @Test
    void compoundGeneratorUsesControllerTierForSteamRecipes() {
        var steam = ResourceLocation.parse("gtceu:steam_turbine");
        var node = RecipeNode.create(steam, "Steam", 20, 1024, GTVoltageTier.HV);
        node.setRecipeCategoryId(steam);
        node.setGenerator(true);

        var tiers = List.of(GTVoltageTier.LV, GTVoltageTier.MV, GTVoltageTier.HV);
        var controllers = List.of("lv_compound_generator", "mv_compound_generator", "hv_compound_generator");
        for (int i = 0; i < tiers.size(); i++) {
            var tier = tiers.get(i);
            var controller = ResourceLocation.parse("gtceu:" + controllers.get(i));
            node.setMachineIcon(controller);
            node.setTargetTier(GTVoltageTier.HV);
            assertTrue(node.isMultiblock());
            assertEquals(controller, node.getMachineIcon());
            assertEquals(tier, node.getTargetTier());
            assertEquals(tier, GTTurbineHelper.getTurbineBaseTier(node));
            assertEquals(tier, GTTurbineHelper.getRotorHolderTier(node));
            assertEquals(tier, GTTurbineHelper.getDynamoTier(node));
            assertEquals(tier.getVoltage() * 2.0, GTTurbineHelper.getTurbineBaseProduction(node));

            var saved = node.serializeNBT();
            saved.putString("targetTier", GTVoltageTier.HV.name());
            var restored = RecipeNode.deserializeNBT(saved);
            assertEquals(tier, restored.getTargetTier());
        }
    }

    @Test
    void compoundGeneratorReportsZeroParallelUntilFuelFitsItsDynamoCapacity() {
        var steam = ResourceLocation.parse("gtceu:steam_turbine");
        var node = RecipeNode.create(steam, "Steam", 20, 128, GTVoltageTier.MV);
        node.setRecipeCategoryId(steam);
        node.setGenerator(true);
        node.setMachineIcon(ResourceLocation.parse("gtceu:lv_compound_generator"));
        assertEquals(0, node.getTotalParallel());

        var hatchId = ResourceLocation.parse("gtceu:lv_energy_output_hatch");
        var hatch = new GTEnergyHatchAddon(hatchId.toString(), "LV Dynamo Hatch", "", hatchId,
                GTVoltageTier.LV, 2, false, false, false, true);
        var adapter = ModAdapterRegistry.getAdapterForNode(node);
        adapter.handleInstallAddon(node, hatch, false);
        adapter.handleInstallAddon(node, hatch, false);
        assertEquals(1, node.getTotalParallel());
        assertEquals(128.0, node.asMachine().getSingleMachinePower());

        adapter.handleUninstallAddon(node, hatch);
        assertEquals(0, node.getTotalParallel());
        assertEquals(0.0, node.asMachine().getSingleMachinePower());
    }

    @Test
    void compoundGeneratorOutputScalesWithMatchingDynamoHatches() {
        var steam = ResourceLocation.parse("gtceu:steam_turbine");
        var node = RecipeNode.create(steam, "Steam", 20, 32, GTVoltageTier.LV);
        node.setRecipeCategoryId(steam);
        node.setGenerator(true);
        node.setMachineIcon(ResourceLocation.parse("gtceu:lv_compound_generator"));
        assertEquals(8, GTEnergyHatchCalculator.getMaxAllowedEnergyHatches(node));
        assertEquals(64.0, node.getGeneratorMaxEUt());
        assertEquals(64.0, node.asMachine().getSingleMachinePower());

        var hatchId = ResourceLocation.parse("gtceu:lv_energy_output_hatch");
        var hatch = new GTEnergyHatchAddon(hatchId.toString(), "LV Dynamo Hatch", "", hatchId,
                GTVoltageTier.LV, 2, false, false, false, true);
        assertTrue(GTAddonCompatibilityHandler.getApplicableAddonCategories(node).contains(AddonCategory.ENERGY_HATCH));
        assertTrue(GTAddonCompatibilityHandler.isAddonCompatible(node, hatch));
        assertTrue(GTAddonCompatibilityHandler.canInstallAddon(node, hatch));
        for (int i = 1; i <= 9; i++) {
            GTAddonLifecycleHandler.onAddonInstalled(node, hatch.copy());
            int slices = Math.min(i, 8);
            assertEquals(slices * 64.0, node.getGeneratorMaxEUt());
            assertEquals(slices * 64.0, node.asMachine().getSingleMachinePower());
            assertEquals(slices * 2, node.getTotalParallel());
        }

        node.getAddons().add(hatch.copy());
        var imported = RecipeNode.deserializeNBT(node.serializeNBT());
        assertEquals(9L, imported.getAddons().stream().filter(GTEnergyHatchAddon.class::isInstance).count());
        assertEquals(512.0, imported.getGeneratorMaxEUt());
        assertEquals(512.0, imported.getSingleMachineEUt());
    }

    @Test
    void compoundGeneratorBillOfMaterialsFollowsSliceCount() {
        var controller = ResourceLocation.parse("gtceu:lv_compound_generator");
        var casing = ResourceLocation.parse("gtceu:steam_machine_casing");
        var dynamo = ResourceLocation.parse("gtceu:lv_energy_output_hatch");
        var steam = ResourceLocation.parse("gtceu:steam_turbine");
        var node = RecipeNode.create(steam, "Steam", 20, 32, GTVoltageTier.LV);
        node.setRecipeCategoryId(steam);
        node.setGenerator(true);
        node.setMachineIcon(controller);

        MultiblockStructureCatalog.clearStructure(controller);
        try {
            for (int slices : List.of(1, 8)) {
                MultiblockStructureCatalog.registerManualStructure(new MultiblockStructureDef(controller, "BCG", List.of(
                        new MultiblockStructurePart(controller, "BCG", 1, PartCategory.CONTROLLER),
                        new MultiblockStructurePart(casing, "Casing", slices * 4, PartCategory.CASING),
                        new MultiblockStructurePart(dynamo, "LV Dynamo Hatch", slices, PartCategory.HATCH_BUS)
                ), 0, slices, 0, 0, 1, 1, 0));
            }

            for (int slices : List.of(1, 8)) {
                node.getAddons().clear();
                if (slices > 1) {
                    for (int i = 0; i < slices; i++) {
                        node.getAddons().add(new GTEnergyHatchAddon(dynamo.toString(), "LV Dynamo Hatch", "", dynamo,
                                GTVoltageTier.LV, 2, false, false, false, true));
                    }
                }
                var parts = GTCEuBOMHelper.resolveGTMultiblockParts(node, true);
                assertEquals(slices * 4, parts.stream().filter(p -> casing.equals(p.itemId())).mapToInt(MultiblockStructurePart::amount).sum());
                assertEquals(slices, parts.stream().filter(p -> dynamo.equals(p.itemId())).mapToInt(MultiblockStructurePart::amount).sum());
            }
        } finally {
            MultiblockStructureCatalog.clearStructure(controller);
        }
    }

    @Test
    void compoundGeneratorHeaderDoesNotHandleTurbineControls() {
        var steam = ResourceLocation.parse("gtceu:steam_turbine");
        var node = RecipeNode.create(steam, "Steam", 20, 32, GTVoltageTier.LV);
        node.setRecipeCategoryId(steam);
        node.setGenerator(true);
        node.setMachineIcon(ResourceLocation.parse("gtceu:lv_compound_generator"));
        assertTrue(node.isTurbine());
        var handler = new GTCEuMachineDialogHeaderHandler(new GTCEuMachineDialogState());
        assertFalse(handler.handleDialogHeaderClick(null, node, 0, 0, 360, 225, 50, 0, null, null));
        assertFalse(handler.handleDialogHeaderScroll(null, node, 0, 0, 360, 225, 50, 1));
    }

    @Test
    @DisplayName("Verify that EBF node with plasma recipe name is not classified as turbine")
    void testEbfNodeWithPlasmaInNameIsNotTurbine() {
        ResourceLocation ebfId = ResourceLocation.tryParse("gtceu:electric_blast_furnace");
        RecipeNode node = RecipeNode.create(ebfId, "Electric Blast Furnace (Abyssal Plasma Ingot)", 100.0, 1920.0, GTVoltageTier.EV);
        node.setRecipeCategoryId(ebfId);
        node.setMultiblock(true);

        assertFalse(GTTurbineHelper.isTurbine(node), "EBF node with plasma in name must not be classified as a turbine");
        assertFalse(GTTurbineHelper.isLargeTurbine(node), "EBF node must not be classified as a large turbine");
        assertFalse(node.isTurbine(), "RecipeNode.isTurbine() must return false for EBF");
        assertFalse(node.isLargeTurbine(), "RecipeNode.isLargeTurbine() must return false for EBF");

        List<AddonCategory> cats = MachineAddon.getRelevantCategories(node);
        assertFalse(cats.contains(AddonCategory.ROTOR), "EBF must not have ROTOR addon category");
        assertTrue(cats.contains(AddonCategory.COIL), "EBF must have COIL addon category");
        assertTrue(cats.contains(AddonCategory.ENERGY_HATCH), "EBF must have ENERGY_HATCH addon category");
        assertTrue(cats.contains(AddonCategory.MAINTENANCE), "EBF must have MAINTENANCE addon category");
        assertTrue(cats.contains(AddonCategory.HATCH_BUS), "EBF must have HATCH_BUS addon category");
        assertFalse(cats.contains(AddonCategory.PARALLEL), "Standard EBF must not have PARALLEL addon category");
    }

    @Test
    @DisplayName("Verify that EBF node with turbine recipe name is not classified as turbine")
    void testEbfNodeWithTurbineInNameIsNotTurbine() {
        ResourceLocation ebfId = ResourceLocation.tryParse("gtceu:electric_blast_furnace");
        RecipeNode node = RecipeNode.create(ebfId, "Electric Blast Furnace (Turbine Housing)", 100.0, 1920.0, GTVoltageTier.EV);
        node.setRecipeCategoryId(ebfId);
        node.setMultiblock(true);

        assertFalse(GTTurbineHelper.isTurbine(node));
        assertFalse(GTTurbineHelper.isLargeTurbine(node));
        assertFalse(node.isTurbine());
        assertFalse(node.isLargeTurbine());

        List<AddonCategory> cats = MachineAddon.getRelevantCategories(node);
        assertFalse(cats.contains(AddonCategory.ROTOR));
        assertTrue(cats.contains(AddonCategory.COIL));
    }

    @Test
    @DisplayName("Verify that actual Large Steam Turbine is correctly detected and has rotor category")
    void testActualLargeSteamTurbineIsDetected() {
        ResourceLocation turbineId = ResourceLocation.tryParse("gtceu:large_steam_turbine");
        ResourceLocation categoryId = ResourceLocation.tryParse("gtceu:steam_turbine");
        RecipeNode node = RecipeNode.create(turbineId, "Large Steam Turbine", 20.0, 1024.0, GTVoltageTier.HV);
        node.setRecipeCategoryId(categoryId);
        node.setMultiblock(true);
        node.setGenerator(true);

        assertTrue(GTTurbineHelper.isTurbine(node), "Large Steam Turbine must be detected as turbine");
        assertTrue(GTTurbineHelper.isLargeTurbine(node), "Large Steam Turbine must be detected as large turbine");
        assertTrue(node.isTurbine());
        assertTrue(node.isLargeTurbine());

        List<AddonCategory> cats = MachineAddon.getRelevantCategories(node);
        assertTrue(cats.contains(AddonCategory.ROTOR), "Turbine must have ROTOR category");
        assertTrue(cats.contains(AddonCategory.MAINTENANCE), "Turbine must have MAINTENANCE category");
        assertFalse(cats.contains(AddonCategory.COIL), "Turbine must not have COIL category");
        assertFalse(cats.contains(AddonCategory.ENERGY_HATCH), "Turbine must not have regular consumer ENERGY_HATCH category in applicable list");
    }

    @Test
    @DisplayName("Verify that actual Large Plasma Turbine is correctly detected")
    void testActualLargePlasmaTurbineIsDetected() {
        ResourceLocation turbineId = ResourceLocation.tryParse("gtceu:large_plasma_turbine");
        ResourceLocation categoryId = ResourceLocation.tryParse("gtceu:plasma_turbine");
        RecipeNode node = RecipeNode.create(turbineId, "Large Plasma Turbine", 20.0, 16384.0, GTVoltageTier.IV);
        node.setRecipeCategoryId(categoryId);
        node.setMultiblock(true);
        node.setGenerator(true);

        assertTrue(GTTurbineHelper.isTurbine(node));
        assertTrue(GTTurbineHelper.isLargeTurbine(node));
        assertTrue(node.isTurbine());
        assertTrue(node.isLargeTurbine());

        List<AddonCategory> cats = MachineAddon.getRelevantCategories(node);
        assertTrue(cats.contains(AddonCategory.ROTOR));
        assertTrue(cats.contains(AddonCategory.MULTIBLOCK_TRAIT));
    }

    @Test
    @DisplayName("Verify that EBF node with Beryllium and mixed workstations is not classified as turbine")
    void testEbfBerylliumWithTurbineInWorkstationsIsNotTurbine() {
        ResourceLocation ebfId = ResourceLocation.tryParse("gtceu:electric_blast_furnace");
        ResourceLocation turbineWs = ResourceLocation.tryParse("gtceu:large_gas_turbine");
        RecipeNode node = RecipeNode.create(ebfId, "Electric Blast Furnace (Beryllium Ingot)", 120.0, 1920.0, GTVoltageTier.EV);
        node.setRecipeCategoryId(ebfId);
        node.setMultiblock(true);
        // Even if candidate workstations somehow contain a turbine
        node.getAvailableWorkstations().add(turbineWs);

        assertFalse(GTTurbineHelper.isTurbine(node), "EBF with turbine in candidate workstations must still not be classified as a turbine");
        assertFalse(GTTurbineHelper.isLargeTurbine(node));
        assertFalse(node.isTurbine());
        assertFalse(node.isLargeTurbine());

        List<AddonCategory> cats = MachineAddon.getRelevantCategories(node);
        assertFalse(cats.contains(AddonCategory.ROTOR));
        assertTrue(cats.contains(AddonCategory.COIL));
        assertTrue(cats.contains(AddonCategory.ENERGY_HATCH));
    }

    @Test
    @DisplayName("Verify that Catalytic Hellfire Energized Furnace (CHEF / ultimate_ebf) with rotor holder is not classified as turbine")
    void testChefIsNotTurbine() {
        ResourceLocation chefId = ResourceLocation.tryParse("gtceu:ultimate_ebf");
        ResourceLocation ebfCatId = ResourceLocation.tryParse("gtceu:electric_blast_furnace");
        MultiblockDetector.registerCoilMultiblock(chefId, ebfCatId);

        RecipeNode node = RecipeNode.create(chefId, "Catalytic Hellfire Energized Furnace [CHEF]", 120.0, 1920.0, GTVoltageTier.UIV);
        node.setRecipeCategoryId(ebfCatId);
        node.setMultiblock(true);

        assertFalse(GTTurbineHelper.isTurbine(node), "CHEF must not be classified as a turbine");
        assertFalse(GTTurbineHelper.isLargeTurbine(node));
        assertFalse(node.isTurbine());
        assertFalse(node.isLargeTurbine());

        List<AddonCategory> cats = MachineAddon.getRelevantCategories(node);
        assertFalse(cats.contains(AddonCategory.ROTOR), "CHEF must not have ROTOR category");
        assertTrue(cats.contains(AddonCategory.COIL), "CHEF must have COIL category");
        assertTrue(cats.contains(AddonCategory.ENERGY_HATCH), "CHEF must have ENERGY_HATCH category");
    }

    @Test
    @DisplayName("Verify that a non-turbine multiblock using rotor holder as building block is NOT classified as turbine")
    void testBuildingBlockUsingRotorHolderIsNotClassifiedAsTurbine() {
        ResourceLocation crackerId = ResourceLocation.tryParse("gtceu:cracker");
        ResourceLocation crackingCat = ResourceLocation.tryParse("gtceu:cracker");

        RecipeNode node = RecipeNode.create(crackerId, "Oil Cracking Unit", 1.0, 120.0, GTVoltageTier.MV);
        node.setRecipeCategoryId(crackingCat);
        node.setMultiblock(true);
        node.setMachineIcon(crackerId);

        assertFalse(node.isTurbine(), "Cracker using rotor holder as casing must NOT be classified as a turbine");
        assertFalse(node.isLargeTurbine(), "Cracker must NOT be classified as large turbine");
        assertFalse(MultiblockDetector.isTurbineMachine(crackerId));

        List<AddonCategory> cats = MachineAddon.getRelevantCategories(node);
        assertFalse(cats.contains(AddonCategory.ROTOR), "Cracker must NOT have ROTOR category");
    }

    @Test
    @DisplayName("Verify Large Gas Turbine with official GTCEu naming has ROTOR category")
    void testLargeGasTurbineDetectionAndRotorCategory() {
        ResourceLocation gasTurbineId = ResourceLocation.tryParse("gtceu:gas_large_turbine");
        ResourceLocation fuelCatId = ResourceLocation.tryParse("gtceu:gas_turbine_fuels");
        MultiblockDetector.registerTurbine(gasTurbineId, fuelCatId, GTVoltageTier.EV, 4096.0);

        RecipeNode node = RecipeNode.create(gasTurbineId, "Gas Turbine (Nitrobenzene)", 1.0, 4096.0, GTVoltageTier.EV);
        node.setRecipeCategoryId(fuelCatId);
        node.setMultiblock(true);
        node.setMachineIcon(gasTurbineId);

        assertTrue(node.isTurbine(), "Gas turbine node must be recognized as turbine");
        assertTrue(node.isLargeTurbine(), "Gas turbine multiblock must be recognized as large turbine");

        List<AddonCategory> cats = MachineAddon.getRelevantCategories(node);
        assertTrue(cats.contains(AddonCategory.ROTOR), "Gas turbine must include ROTOR category");
        assertTrue(cats.contains(AddonCategory.MAINTENANCE), "Gas turbine must include MAINTENANCE category");
    }

    @Test
    @DisplayName("Verify Large Steam Turbine with official GTCEu naming has ROTOR category")
    void testLargeSteamTurbineDetectionAndRotorCategory() {
        ResourceLocation steamTurbineId = ResourceLocation.tryParse("gtceu:steam_large_turbine");
        ResourceLocation steamCatId = ResourceLocation.tryParse("gtceu:steam_turbine_fuels");
        MultiblockDetector.registerTurbine(steamTurbineId, steamCatId, GTVoltageTier.HV, 1024.0);

        RecipeNode node = RecipeNode.create(steamTurbineId, "Large Steam Turbine", 1.0, 1024.0, GTVoltageTier.HV);
        node.setRecipeCategoryId(steamCatId);
        node.setMultiblock(true);
        node.setMachineIcon(steamTurbineId);

        assertTrue(node.isTurbine(), "Steam turbine node must be recognized as turbine");
        assertTrue(node.isLargeTurbine(), "Steam turbine multiblock must be recognized as large turbine");

        List<AddonCategory> cats = MachineAddon.getRelevantCategories(node);
        assertTrue(cats.contains(AddonCategory.ROTOR), "Steam turbine must include ROTOR category");
    }

    @Test
    @DisplayName("Verify Large Plasma Turbine with official GTCEu naming has ROTOR category")
    void testLargePlasmaTurbineDetectionAndRotorCategory() {
        ResourceLocation plasmaTurbineId = ResourceLocation.tryParse("gtceu:plasma_large_turbine");
        ResourceLocation plasmaCatId = ResourceLocation.tryParse("gtceu:plasma_generator_fuels");
        MultiblockDetector.registerTurbine(plasmaTurbineId, plasmaCatId, GTVoltageTier.IV, 16384.0);

        RecipeNode node = RecipeNode.create(plasmaTurbineId, "Large Plasma Turbine", 1.0, 16384.0, GTVoltageTier.IV);
        node.setRecipeCategoryId(plasmaCatId);
        node.setMultiblock(true);
        node.setMachineIcon(plasmaTurbineId);

        assertTrue(node.isTurbine(), "Plasma turbine node must be recognized as turbine");
        assertTrue(node.isLargeTurbine(), "Plasma turbine multiblock must be recognized as large turbine");

        List<AddonCategory> cats = MachineAddon.getRelevantCategories(node);
        assertTrue(cats.contains(AddonCategory.ROTOR), "Plasma turbine must include ROTOR category");
    }

    @Test
    @DisplayName("Verify bidirectional alias mapping between official and legacy turbine IDs")
    void testTurbineBidirectionalAliasRegistration() {
        ResourceLocation officialGas = ResourceLocation.tryParse("gtceu:gas_large_turbine");
        ResourceLocation legacyGas = ResourceLocation.tryParse("gtceu:large_gas_turbine");

        MultiblockDetector.registerTurbine(officialGas, null, GTVoltageTier.EV, 4096.0);

        assertTrue(MultiblockDetector.isTurbineMachine(officialGas));
        assertTrue(MultiblockDetector.isTurbineMachine(legacyGas));
        assertEquals(GTVoltageTier.EV, MultiblockDetector.getTurbineBaseTier(officialGas));
        assertEquals(GTVoltageTier.EV, MultiblockDetector.getTurbineBaseTier(legacyGas));
    }

    @Test
    @DisplayName("Verify Distillation Tower is strictly excluded from turbine classification")
    void testDistillationTowerRegressionNotTurbine() {
        ResourceLocation dtId = ResourceLocation.tryParse("gtceu:distillation_tower");
        RecipeNode node = RecipeNode.create(dtId, "Distillation Tower (Light Fuel)", 100.0, 64.0, GTVoltageTier.MV);
        node.setRecipeCategoryId(dtId);
        node.setMachineIcon(dtId);
        node.setMultiblock(true);
        node.setGenerator(false);

        assertFalse(GTTurbineHelper.isTurbine(node));
        assertFalse(GTTurbineHelper.isLargeTurbine(node));
        assertFalse(node.isTurbine());
        assertFalse(node.isLargeTurbine());
        assertFalse(MultiblockDetector.isTurbineMachine(dtId));
        assertFalse(MultiblockDetector.isTurbineRecipeCategory(dtId));

        List<AddonCategory> cats = MachineAddon.getRelevantCategories(node);
        assertFalse(cats.contains(AddonCategory.ROTOR), "Distillation Tower must never have ROTOR category");
    }
}
