package com.gtceu.calcboard.client.gui.tutorial.model;

import net.minecraft.network.chat.Component;

/**
 * Encapsulates contextual mini-hint parameters.
 */
public record ContextualNudge(
    String nudgeId,
    NudgeTriggerType triggerType,
    @javax.annotation.Nonnull Component message,
    String targetShortcutKey,
    String relatedChapterId
) {}
