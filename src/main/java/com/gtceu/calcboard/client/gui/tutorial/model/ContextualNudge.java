package com.gtceu.calcboard.client.gui.tutorial.model;

import net.minecraft.network.chat.Component;

import javax.annotation.Nonnull;

/**
 * Encapsulates contextual mini-hint parameters.
 */
public record ContextualNudge(
    String nudgeId,
    NudgeTriggerType triggerType,
    @Nonnull Component message,
    String targetShortcutKey,
    String relatedChapterId
) {}
