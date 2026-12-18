package com.gtceu.calcboard.client.gui.tutorial.model;

import com.gtceu.calcboard.api.storage.BoardPage;
import com.gtceu.calcboard.client.gui.tutorial.TutorialStep;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

import javax.annotation.Nonnull;

/**
 * Definition contract for modular topic-based academy chapters.
 */
public interface ITutorialChapter {
    String getChapterId();

    @Nonnull Component getTitle();

    @Nonnull Component getDescription();

    ResourceLocation getIconTexture();

    List<TutorialStep> getSteps();

    void onChapterEnter(BoardPage tutorialPage);
}
