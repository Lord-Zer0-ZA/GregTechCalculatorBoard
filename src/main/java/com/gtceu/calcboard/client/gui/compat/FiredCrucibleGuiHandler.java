package com.gtceu.calcboard.client.gui.compat;

import com.gtceu.calcboard.api.history.BoardCommand;
import com.gtceu.calcboard.api.model.FlowGraph;
import com.gtceu.calcboard.api.model.RecipeNode;
import com.gtceu.calcboard.client.gui.compat.vanilla.VanillaModGuiHandler;
import com.gtceu.calcboard.client.gui.render.NodeCardRenderer;
import com.gtceu.calcboard.client.gui.widget.NodeWidget;
import com.gtceu.calcboard.compat.exnihilo.FiredCrucible;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

final class FiredCrucibleGuiHandler extends VanillaModGuiHandler {
    @Override public String getModId() { return FiredCrucible.MOD; }

    @Override
    public void renderCardControls(GuiGraphics graphics, Font font, RecipeNode node, int x, int row2Y,
                                   int cardW, int mouseX, int mouseY, boolean isGlowing) {
        String label = font.plainSubstrByWidth(FiredCrucible.status(node).getString(), cardW - 24);
        NodeCardRenderer.drawBtn(graphics, font, label, x + 6, row2Y, cardW - 12, 14, mouseX, mouseY,
                node.isOperational() ? 0xFFFFAA55 : 0xFFFFDD77, false, false);
    }

    @Override
    public boolean handleControlClick(NodeWidget widget, RecipeNode node, double mouseX, double mouseY, int button) {
        if (!isTierOrSpeedControlHovered(node, mouseX, mouseY) || button > 1 || !FiredCrucible.validYield(node)) return false;
        widget.commitCountEdit();
        var old = node.getProperties().get(FiredCrucible.SOURCE);
        var next = FiredCrucible.cycle(old, button == 1 ? -1 : 1);
        node.getProperties().set(FiredCrucible.SOURCE, next);
        widget.invalidateCache();
        var parent = widget.getParent();
        if (parent != null) {
            parent.recordCommand(new SelectHeat(node.getId(), old, next));
            parent.markSummaryDirty();
        }
        return true;
    }

    private record SelectHeat(String id, String old, String next) implements BoardCommand {
        @Override public String getDescription() { return "Change crucible heat source"; }
        @Override public void undo(FlowGraph graph) { apply(graph, old); }
        @Override public void redo(FlowGraph graph) { apply(graph, next); }

        private void apply(FlowGraph graph, String value) {
            var node = graph.findNodeById(id);
            if (node != null) node.getProperties().set(FiredCrucible.SOURCE, value);
        }
    }
}
