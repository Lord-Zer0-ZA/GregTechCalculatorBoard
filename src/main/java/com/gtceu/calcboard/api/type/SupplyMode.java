package com.gtceu.calcboard.api.type;

import javax.annotation.Nonnull;

/**
 * Defines the external supply behavior of a Junction/Reroute node.
 */
public enum SupplyMode {
    NONE("gui.gtcalcboard.junction.supply_mode.none", false, false),
    INFINITE("gui.gtcalcboard.junction.supply_mode.infinite", true, false),
    FIXED_RATE("gui.gtcalcboard.junction.supply_mode.fixed_rate", true, false),
    VOID_SINK("gui.gtcalcboard.junction.supply_mode.void_sink", false, true),
    FIXED_DRAIN("gui.gtcalcboard.junction.supply_mode.fixed_drain", false, true),
    LINKED_JUNCTION("gui.gtcalcboard.junction.supply_mode.linked_junction", true, false);

    private final @Nonnull String translationKey;
    private final boolean isExternal;
    private final boolean isSink;

    SupplyMode(@Nonnull String translationKey, boolean isExternal) {
        this(translationKey, isExternal, false);
    }

    SupplyMode(@Nonnull String translationKey, boolean isExternal, boolean isSink) {
        this.translationKey = translationKey;
        this.isExternal = isExternal;
        this.isSink = isSink;
    }

    public @Nonnull String getTranslationKey() {
        return translationKey;
    }

    public boolean isExternal() {
        return isExternal;
    }

    public boolean isSink() {
        return isSink;
    }

    public boolean isFixedDrain() {
        return this == FIXED_DRAIN;
    }
}
