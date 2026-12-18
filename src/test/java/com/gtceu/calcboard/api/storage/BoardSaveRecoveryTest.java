package com.gtceu.calcboard.api.storage;

import com.gtceu.calcboard.testutil.MinecraftBootstrapExtension;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import javax.annotation.Nonnull;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MinecraftBootstrapExtension.class)
class BoardSaveRecoveryTest {

    @TempDir
    Path directory;

    @Test
    void protectsTruncatedSaveUntilSuccessfulRetry() throws Exception {
        Path original = directory.resolve("board.nbt");
        var file = java.util.Objects.requireNonNull(original.toFile());
        NbtIo.writeCompressed(board(false), file);
        byte[] truncated = java.util.Arrays.copyOf(Files.readAllBytes(original), 12);
        Files.write(original, truncated);
        BoardManager.setCustomSaveDirectoryProvider(dir -> file);
        BoardManager manager = BoardManager.getInstance();
        try {
            manager.reloadForCurrentContext();
            assertTrue(manager.hasFailedLoad(file));
            assertFalse(manager.saveToFile(file, 12, 34, 2));
            manager.saveForCurrentContext();
            assertArrayEquals(truncated, Files.readAllBytes(original));

            Path recovery = directory.resolve("recovery.nbt");
            assertTrue(manager.saveToFile(recovery.toFile()));

            NbtIo.writeCompressed(board(false), file);
            assertTrue(manager.loadFromFile(file));
            assertFalse(manager.hasFailedLoad(file));
            assertEquals("Second", manager.getActivePage().getName());
            assertTrue(manager.saveToFile(file));
        } finally {
            BoardManager.setCustomSaveDirectoryProvider(null);
            manager.resetToDefault();
        }
    }

    @Test
    void failedSecondPageDoesNotReplaceLivePagesOrOriginalFile() throws Exception {
        Path original = directory.resolve("board.nbt");
        var file = java.util.Objects.requireNonNull(original.toFile());
        NbtIo.writeCompressed(board(true), file);
        byte[] originalBytes = Files.readAllBytes(original);
        BoardManager manager = BoardManager.getInstance();
        manager.resetToDefault();
        BoardPage active = manager.getActivePage();
        assertFalse(manager.loadFromFile(file));
        assertSame(active, manager.getActivePage());
        assertEquals(1, manager.getPages().size());
        assertFalse(manager.saveToFile(file));
        assertArrayEquals(originalBytes, Files.readAllBytes(original));

        NbtIo.writeCompressed(board(false), file);
        try {
            assertTrue(manager.loadFromFile(file));
        } finally {
            manager.resetToDefault();
        }
    }

    @Test
    void firstLaunchCanCreateMissingSave() {
        Path original = directory.resolve("board.nbt");
        var file = java.util.Objects.requireNonNull(original.toFile());
        BoardManager.setCustomSaveDirectoryProvider(dir -> file);
        BoardManager manager = BoardManager.getInstance();
        try {
            manager.reloadForCurrentContext();
            assertFalse(manager.hasFailedLoad(file));
            assertEquals(1, manager.getPages().size());
            manager.saveForCurrentContext();
            assertTrue(Files.isRegularFile(original));
        } finally {
            BoardManager.setCustomSaveDirectoryProvider(null);
            manager.resetToDefault();
        }
    }

    private static @Nonnull CompoundTag board(boolean malformedSecondPage) {
        CompoundTag root = new CompoundTag();
        ListTag pages = new ListTag();
        pages.add(BoardPage.createDefault("First").serializeNBT());
        CompoundTag second = BoardPage.createDefault("Second").serializeNBT();
        if (malformedSecondPage) {
            second.putString("graph", "invalid");
        }
        pages.add(second);
        root.put("pages", pages);
        root.putInt("activePageIndex", 1);
        return root;
    }
}
