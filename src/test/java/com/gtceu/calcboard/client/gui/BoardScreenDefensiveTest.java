package com.gtceu.calcboard.client.gui;

import com.gtceu.calcboard.api.storage.BoardManager;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import javax.annotation.Nonnull;

public class BoardScreenDefensiveTest {

    @BeforeEach
    @AfterEach
    public void cleanup() {
        BoardManager.getInstance().resetToDefault();
    }

    @Test
    @DisplayName("RFC-058: children() returns a defensive copy preventing external mutations")
    public void testChildrenReturnsDefensiveCopy() {
        ScreenWithListeners screen = new ScreenWithListeners();
        screen.addListener();
        List<? extends GuiEventListener> c1 = screen.children();
        List<? extends GuiEventListener> c2 = screen.children();

        Assertions.assertNotNull(c1);
        Assertions.assertNotNull(c2);
        Assertions.assertNotSame(c1, c2);

        int initialSize = c1.size();
        c1.clear();
        Assertions.assertEquals(0, c1.size());
        Assertions.assertEquals(initialSize, screen.children().size());
    }

    @Test
    @DisplayName("RFC-058: Iterating a children snapshot tolerates removal from the screen")
    public void testConcurrentModificationPreventionOnChildrenIteration() {
        ScreenWithListeners screen = new ScreenWithListeners();
        screen.addListener();
        screen.addListener();
        var snapshot = screen.children();

        Assertions.assertDoesNotThrow(() -> snapshot.forEach(listener -> {
            Assertions.assertNotNull(listener);
            screen.removeListener(listener);
        }));
        Assertions.assertEquals(2, snapshot.size());
        Assertions.assertTrue(screen.children().isEmpty());
    }

    private static class ScreenWithListeners extends BoardScreen {
        void addListener() {
            addWidget(Button.builder(Component.empty(), button -> {}).build());
        }

        void removeListener(@Nonnull GuiEventListener listener) {
            removeWidget(listener);
        }
    }
}
