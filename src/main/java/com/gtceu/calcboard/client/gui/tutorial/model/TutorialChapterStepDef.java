package com.gtceu.calcboard.client.gui.tutorial.model;

import com.gtceu.calcboard.api.storage.BoardPage;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

import javax.annotation.Nonnull;

/**
 * Defines execution metadata and setup hook for a single step in a tutorial track or chapter.
 */
public record TutorialChapterStepDef(
    int stepNumber,
    @Nonnull String titleKey,
    @Nonnull String descKey,
    String resultDescKey,
    Consumer<BoardPage> setupAction
) {
    public TutorialChapterStepDef(int stepNumber, @Nonnull String titleKey, @Nonnull String descKey, Consumer<BoardPage> setupAction) {
        this(stepNumber, titleKey, descKey, descKey, setupAction);
    }

    public Component getTitle() {
        return Component.translatable(titleKey);
    }

    public Component getDescription() {
        return Component.translatable(descKey);
    }

    public Component getResultDescription() {
        return Component.translatable(resultDescKey != null ? resultDescKey : descKey);
    }
}
