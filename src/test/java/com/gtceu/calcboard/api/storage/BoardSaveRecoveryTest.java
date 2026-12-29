package com.gtceu.calcboard.api.storage;

import com.gtceu.calcboard.testutil.MinecraftBootstrapExtension;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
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
    void malformedGraphListsBlockCloseAndLogoutUntilLegacyReload() throws Exception {
        Path original = directory.resolve("board.nbt");
        var file = java.util.Objects.requireNonNull(original.toFile());
        BoardManager.setCustomSaveDirectoryProvider(dir -> file);
        BoardManager manager = BoardManager.getInstance();
        manager.resetToDefault();
        BoardPage active = manager.getActivePage();
        try {
            for (String key : new String[]{"nodes", "connections", "frames", "stickyNotes"}) {
                var name = java.util.Objects.requireNonNull(key);
                CompoundTag root = board(false);
                CompoundTag graph = root.getList("pages", Tag.TAG_COMPOUND).getCompound(1).getCompound("graph");
                graph.putString(name, "invalid");
                NbtIo.writeCompressed(root, file);
                byte[] bytes = Files.readAllBytes(original);
                assertFalse(manager.loadFromFile(file), name);
                assertSame(active, manager.getActivePage());
                assertFalse(manager.saveToFile(file, 12, 34, 2));
                manager.saveForCurrentContext();
                assertArrayEquals(bytes, Files.readAllBytes(original));

                ListTag strings = new ListTag();
                strings.add(StringTag.valueOf("invalid"));
                CompoundTag legacy = new CompoundTag();
                legacy.put(name, strings);
                NbtIo.writeCompressed(legacy, file);
                assertFalse(manager.loadFromFile(file), name);
                assertSame(active, manager.getActivePage());
            }

            CompoundTag legacy = new CompoundTag();
            legacy.put("nodes", new ListTag());
            legacy.putDouble("panX", 123);
            NbtIo.writeCompressed(legacy, file);
            assertTrue(manager.loadFromFile(file));
            assertEquals(123, manager.getActivePage().getPanX());
            assertTrue(manager.saveToFile(file));
        } finally {
            BoardManager.setCustomSaveDirectoryProvider(null);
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

    @Test
    void pendingPatternBindingsSurviveSavesAndStayWithTheirBoard() throws Exception {
        // Isolate registration from tests that already initialized the AE2 singleton.
        var constructor = BoardManager.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        BoardManager manager = constructor.newInstance();
        var file = java.util.Objects.requireNonNull(directory.resolve("board.nbt").toFile());
        var other = java.util.Objects.requireNonNull(directory.resolve("other.nbt").toFile());
        CompoundTag root = board(false);
        CompoundTag bindings = new CompoundTag();
        ListTag entries = new ListTag();
        CompoundTag entry = new CompoundTag();
        entry.putString("pageId", java.util.Objects.requireNonNull(
                root.getList("pages", Tag.TAG_COMPOUND).getCompound(0).getString("id")));
        entries.add(entry);
        bindings.put("bindings", entries);
        root.put("ae2Bindings", bindings);
        NbtIo.writeCompressed(root, file);
        assertTrue(manager.loadFromFile(file));

        CompoundTag broken = board(true);
        broken.put("ae2Bindings", new CompoundTag());
        NbtIo.writeCompressed(broken, other);
        assertFalse(manager.loadFromFile(other));
        assertTrue(manager.saveToFile(file));
        assertEquals(bindings, NbtIo.readCompressed(file).get("ae2Bindings"));

        NbtIo.writeCompressed(board(false), other);
        assertTrue(manager.loadFromFile(other));
        assertTrue(manager.saveToFile(other));
        assertFalse(NbtIo.readCompressed(other).contains("ae2Bindings"));

        assertTrue(manager.loadFromFile(file));
        manager.resetToDefault();
        assertTrue(manager.saveToFile(other));
        assertFalse(NbtIo.readCompressed(other).contains("ae2Bindings"));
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
