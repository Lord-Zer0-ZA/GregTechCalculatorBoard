package com.gtceu.calcboard.client.gui.util;

import com.gtceu.calcboard.client.util.ClientSafetyHelper;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;

import java.net.URI;

/**
 * Utility helper to safely prompt a confirmation screen before opening external URIs in the platform browser.
 */
public final class ConfirmLinkHelper {

    private ConfirmLinkHelper() {}

    /**
     * Prompts the player with a confirmation dialog before opening an external URL.
     *
     * @param parent the parent screen to return to after confirmation or cancellation
     * @param url the external URL to open
     */
    public static void openExternalLink(Screen parent, String url) {
        Minecraft mc = ClientSafetyHelper.getMinecraftIfAvailable();
        if (mc == null || url == null || url.isBlank()) return;
        URI target;
        try {
            target = URI.create(url);
        } catch (IllegalArgumentException e) {
            return;
        }

        Screen returnScreen = parent != null ? parent : mc.screen;
        mc.setScreen(new ConfirmLinkScreen(confirmed -> {
            try {
                if (confirmed) {
                    Util.getPlatform().openUri(target);
                }
            } finally {
                mc.setScreen(returnScreen);
            }
        }, url, true));
    }
}
