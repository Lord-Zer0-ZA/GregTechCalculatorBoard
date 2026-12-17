package com.gtceu.calcboard.api.type;

import net.minecraft.network.chat.Component;

import javax.annotation.Nonnull;

/**
 * Visual mode for canvas wire pulse flow animations.
 */
public enum WireAnimationMode {
    RATE_MODULATED("gui.gtcalcboard.wire_anim.rate_modulated"),
    UNIFORM_LEGACY("gui.gtcalcboard.wire_anim.uniform"),
    DISABLED("gui.gtcalcboard.wire_anim.disabled");

    private final @Nonnull String translationKey;

    WireAnimationMode(@Nonnull String translationKey) {
        this.translationKey = translationKey;
    }

    public @Nonnull String getTranslationKey() {
        return translationKey;
    }

    public @Nonnull String getDisplayName() {
        return Component.translatable(translationKey).getString();
    }

    public WireAnimationMode next() {
        WireAnimationMode[] values = values();
        return values[(this.ordinal() + 1) % values.length];
    }
}
