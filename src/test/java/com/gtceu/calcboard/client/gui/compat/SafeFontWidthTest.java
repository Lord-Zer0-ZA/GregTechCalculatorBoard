package com.gtceu.calcboard.client.gui.compat;

import com.gtceu.calcboard.client.gui.compat.greate.GreateModGuiHandler;
import com.gtceu.calcboard.client.gui.compat.gtceu.GTCEuNodeCardGuiHandler;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SafeFontWidthTest {
    @Test
    void nullTextUsesFallbackWithoutAccessingTheFont() throws Exception {
        for (Class<?> handler : new Class<?>[]{GenericModGuiHandler.class, GreateModGuiHandler.class, GTCEuNodeCardGuiHandler.class}) {
            var method = handler.getDeclaredMethod("safeFontWidth", String.class, int.class);
            method.setAccessible(true);
            assertEquals(37, method.invoke(null, null, 37), handler.getSimpleName());
        }
    }
}
