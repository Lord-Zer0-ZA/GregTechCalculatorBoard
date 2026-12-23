package com.gtceu.calcboard.api.solver;

import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.api.model.IngredientStack;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.api.storage.BoardPage;
import com.gtceu.calcboard.api.type.EnergyType;
import com.gtceu.calcboard.api.type.GTVoltageTier;

import java.util.*;

/**
 * Pure calculation engine for aggregating multi-page process balances, cross-page flows,
 * total power production/consumption, and per-item source/sink contributions.
 */
public final class GlobalBalanceAggregator {

    private GlobalBalanceAggregator() {}

    /**
     * Aggregates process summaries across the specified collection of BoardPage instances.
     */
    public static GlobalBalanceSummary compute(Collection<BoardPage> pages) {
        if (pages == null || pages.isEmpty()) {
            return GlobalBalanceSummary.empty();
        }

        List<BoardPage> selectedPagesList = new ArrayList<>(pages);
        double totalGeneratedEUt = 0.0;
        double totalConsumedEUt = 0.0;
        GTVoltageTier highestTier = GTVoltageTier.ULV;
        int totalMachineCount = 0;
        Map<String, Integer> machineBreakdown = new LinkedHashMap<>();

        Map<IngredientStack, Double> totalProduction = new LinkedHashMap<>();
        Map<IngredientStack, Double> totalConsumption = new LinkedHashMap<>();

        Map<IngredientStack, List<GlobalBalanceSummary.PageContribution>> itemContributions = new LinkedHashMap<>();

        for (BoardPage page : selectedPagesList) {
            if (page == null || page.getGraph() == null || page.isModuleSubPage()) continue;

            FlowGraph graph = page.getGraph();
            BalanceSummary pageSummary = (!graph.isSummaryDirty() && graph.getCachedSummary() != null)
                ? graph.getCachedSummary()
                : FlowGraphSolver.computeSummary(graph);

            totalMachineCount += pageSummary.totalMachineCount();
            for (Map.Entry<String, Integer> entry : pageSummary.machineBreakdown().entrySet()) {
                machineBreakdown.put(entry.getKey(), machineBreakdown.getOrDefault(entry.getKey(), 0) + entry.getValue());
            }

            if (pageSummary.highestVoltageTier() != null && pageSummary.highestVoltageTier().ordinal() > highestTier.ordinal()) {
                highestTier = pageSummary.highestVoltageTier();
            }

            for (RecipeNode node : graph.getNodes()) {
                double nodeEffectiveEUt = node.getEffectiveTotalEUt();
                if (node.getEnergyType() == EnergyType.ELECTRIC_FE) {
                    nodeEffectiveEUt = nodeEffectiveEUt / 4.0;
                } else if (node.getEnergyType() != EnergyType.ELECTRIC_EU) {
                    nodeEffectiveEUt = 0.0;
                }

                if (node.isGenerator()) {
                    totalGeneratedEUt += nodeEffectiveEUt;
                } else {
                    totalConsumedEUt += nodeEffectiveEUt;
                }
                if (node.getEnergyType() == EnergyType.ELECTRIC_EU && node.getTargetTier() != null && node.getTargetTier().ordinal() > highestTier.ordinal()) {
                    highestTier = node.getTargetTier();
                }
            }

            Map<IngredientStack, Double> pageProd = pageSummary.totalProduction();
            Map<IngredientStack, Double> pageCons = pageSummary.totalConsumption();

            // Alternatives can overlap. Only the selected type and ID identify a balance row.
            Set<IngredientStack> pageStacks = new LinkedHashSet<>(pageProd.keySet());
            pageStacks.addAll(pageCons.keySet());
            for (IngredientStack stack : pageStacks) {
                double produced = pageProd.getOrDefault(stack, 0.0);
                double consumed = pageCons.getOrDefault(stack, 0.0);
                if (produced == 0 && consumed == 0) continue;

                if (produced != 0) totalProduction.merge(stack, produced, Double::sum);
                if (consumed != 0) totalConsumption.merge(stack, consumed, Double::sum);
                itemContributions.computeIfAbsent(stack, k -> new ArrayList<>())
                    .add(new GlobalBalanceSummary.PageContribution(page.getId(), page.getName(), produced, consumed));
            }
        }

        Map<IngredientStack, Double> rawInputs = new LinkedHashMap<>();
        Map<IngredientStack, Double> netOutputs = new LinkedHashMap<>();
        Map<IngredientStack, Double> fullyBalanced = new LinkedHashMap<>();

        for (IngredientStack stack : itemContributions.keySet()) {
            double produced = totalProduction.getOrDefault(stack, 0.0);
            double consumed = totalConsumption.getOrDefault(stack, 0.0);
            double delta = produced - consumed;

            if (Math.abs(delta) < 0.0001) {
                fullyBalanced.put(stack, produced);
            } else if (delta > 0) {
                netOutputs.put(stack, delta);
            } else {
                rawInputs.put(stack, -delta);
            }
        }

        double netEUt = totalConsumedEUt - totalGeneratedEUt;
        return new GlobalBalanceSummary(
            selectedPagesList,
            totalGeneratedEUt,
            totalConsumedEUt,
            netEUt,
            highestTier,
            totalMachineCount,
            machineBreakdown,
            totalProduction,
            totalConsumption,
            netOutputs,
            rawInputs,
            fullyBalanced,
            itemContributions
        );
    }
}
