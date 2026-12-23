package com.gtceu.calcboard.client.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SoundInstance;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Centralized defensive helpers for client-side Minecraft resources,
 * ensuring safe execution across window resizing, focus shifts, and headless environments.
 */
public final class ClientSafetyHelper {

    private ClientSafetyHelper() {}

    /** The singleton can be absent during startup and in headless tests. */
    public static @Nullable Minecraft getMinecraftIfAvailable() {
        return Minecraft.getInstance();
    }

    public static @Nullable Font getFontIfAvailable() {
        Minecraft mc = getMinecraftIfAvailable();
        return mc != null ? mc.font : null;
    }

    public static boolean isShiftDown() {
        Minecraft mc = getMinecraftIfAvailable();
        if (mc == null) return false;
        try {
            return Screen.hasShiftDown();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isControlDown() {
        Minecraft mc = getMinecraftIfAvailable();
        if (mc == null) return false;
        try {
            return Screen.hasControlDown();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isAltDown() {
        Minecraft mc = getMinecraftIfAvailable();
        if (mc == null) return false;
        try {
            return Screen.hasAltDown();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static long getWindowHandleSafely() {
        Minecraft mc = getMinecraftIfAvailable();
        if (mc == null) return 0L;
        try {
            return mc.getWindow().getWindow();
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    public static void playSoundSafely(@Nullable SoundInstance sound) {
        Minecraft mc = getMinecraftIfAvailable();
        if (mc == null || sound == null) return;
        mc.getSoundManager().play(sound);
    }

    public static EditBox createEditBox(int x, int y, int width, int height, @Nonnull Component label) {
        Font font = getFontIfAvailable();
        if (font != null) return new EditBox(font, x, y, width, height, label);

        // Headless tests exercise text and focus without rendering or a font engine.
        @SuppressWarnings("null")
        EditBox headless = new EditBox(null, x, y, width, height, label);
        return headless;
    }

    public static int safeFontWidth(@Nullable String text, int defaultWidth) {
        if (text == null) return defaultWidth;
        try {
            Font font = getFontIfAvailable();
            return font != null ? font.width(text) : defaultWidth;
        } catch (Throwable ignored) {
            return defaultWidth;
        }
    }

    public static int getStringWidth(Font font, String text) {
        if (text == null || text.isEmpty()) return 0;
        if (font != null) {
            try {
                return font.width(text);
            } catch (Throwable ignored) {
                return text.length() * 6;
            }
        }
        return text.length() * 6;
    }
}
