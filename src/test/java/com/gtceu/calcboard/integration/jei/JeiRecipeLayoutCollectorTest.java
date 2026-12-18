package com.gtceu.calcboard.integration.jei;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JeiRecipeLayoutCollectorTest {
    @Test
    void proxyBuilderRequiresCollector() {
        assertNull(JeiRecipeLayoutCollector.createProxyBuilder(null));
        assertNotNull(JeiRecipeLayoutCollector.createProxyBuilder(new JeiRecipeLayoutCollector()));
    }
}
