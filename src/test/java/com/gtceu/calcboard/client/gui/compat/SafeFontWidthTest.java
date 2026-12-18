package com.gtceu.calcboard.client.gui.compat;

import com.gtceu.calcboard.client.util.ClientSafetyHelper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SafeFontWidthTest {
    @Test
    void nullTextUsesFallbackWithoutAccessingTheFont() {
        assertEquals(37, ClientSafetyHelper.safeFontWidth(null, 37));
    }

    @Test
    void missingFontUsesCallerWidth() {
        assertEquals(42, ClientSafetyHelper.safeFontWidth("HV", 42));
    }
}
