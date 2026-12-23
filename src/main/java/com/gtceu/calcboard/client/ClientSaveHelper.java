package com.gtceu.calcboard.client;

import com.gtceu.calcboard.client.util.ClientSafetyHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelResource;

import java.io.File;

/**
 * Client-only helper for resolving singleplayer and multiplayer save file paths.
 */
public final class ClientSaveHelper {

    private ClientSaveHelper() {}

    public static File getClientSaveFile(File defaultSaveDir) {
        Minecraft mc = ClientSafetyHelper.getMinecraftIfAvailable();
        if (mc != null) {
            // Case 1: Singleplayer world
            var singleplayer = mc.getSingleplayerServer();
            if (singleplayer != null) {
                try {
                    File worldRoot = singleplayer.getWorldPath(LevelResource.ROOT).toFile();
                    File dir = new File(worldRoot, "gtcalcboard");
                    if (!dir.exists()) dir.mkdirs();
                    return new File(dir, "personal_board.nbt");
                } catch (Throwable ignored) {}
            }

            // Case 2: Dedicated multiplayer server connection
            var server = mc.getCurrentServer();
            String ip = server == null ? null : server.ip;
            if (ip != null && !ip.isEmpty()) {
                String safeIp = ip.replaceAll("[^a-zA-Z0-9.-]", "_");
                File dir = new File(defaultSaveDir, "servers/" + safeIp);
                if (!dir.exists()) dir.mkdirs();
                return new File(dir, "personal_board.nbt");
            }
        }
        return null;
    }
}
