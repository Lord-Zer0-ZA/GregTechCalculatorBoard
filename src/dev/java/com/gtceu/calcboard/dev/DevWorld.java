package com.gtceu.calcboard.dev;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.nio.file.Files;
import java.nio.file.LinkOption;

@Mod.EventBusSubscriber(modid = "gtcalcboard")
public final class DevWorld {
    private static final String NAME = "CalcBoard Dev";
    private static boolean started;

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (started || event.phase != TickEvent.Phase.END) return;
        var client = Minecraft.getInstance();
        if (!(client.screen instanceof TitleScreen title) || client.getOverlay() != null) return;
        started = true;

        var path = client.getLevelSource().getBaseDir().resolve(NAME);
        var flows = client.createWorldOpenFlows();
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
            var settings = new LevelSettings(NAME, GameType.CREATIVE, false, Difficulty.PEACEFUL,
                    true, new GameRules(), WorldDataConfiguration.DEFAULT);
            flows.createFreshLevel(NAME, settings, WorldOptions.defaultWithRandomSeed(), WorldPresets::createNormalWorldDimensions);
        } else if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                && Files.isRegularFile(path.resolve("level.dat"), LinkOption.NOFOLLOW_LINKS)) {
            flows.loadLevel(title, NAME);
        } else {
            LogUtils.getLogger().warn("Skipping automatic launch of incomplete or linked world at {}", path);
        }
    }
}
