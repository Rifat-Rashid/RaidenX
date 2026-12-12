package com.genius.raidenx;

import com.genius.raidenx.OriginalMenuNavigation.Quality;
import java.util.function.IntPredicate;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SecondaryMenuNavigationTest {
    @Test
    public void pausesOnTheAuthoredSelectionsAndRestoresCancelledSound() {
        PauseMenuNavigation menu = new PauseMenuNavigation(Quality.MEDIUM, 70);
        assertEquals(1, menu.sourceFrame());
        assertEquals(PauseMenuNavigation.Choice.RESUME, menu.confirm());

        menu.tap(150, 117);
        assertEquals(8, menu.sourceFrame());
        menu.tap(150, 117);
        assertEquals(23, menu.sourceFrame());
        assertEquals(-1, menu.rowAt(150, 179));
        menu.tap(150, 209);
        assertEquals(Quality.MEDIUM, menu.quality());
        menu.tap(150, 147);
        assertEquals(28, menu.sourceFrame());
        menu.tap(154.8, 87);
        assertEquals(50, menu.volume());
        menu.tap(150, 209);
        assertEquals(70, menu.volume());
        assertEquals(10, menu.sourceFrame());

        menu.back();
        menu.tap(150, 147);
        assertEquals(41, menu.sourceFrame());
        assertEquals(-1, menu.rowAt(150, 117));
        menu.move(-1);
        assertEquals(PauseMenuNavigation.Choice.RESTART, menu.confirm());
    }

    @Test
    public void savesAnOverwriteThroughTheOriginalNameAndContinueFrames() {
        SaveMenuNavigation menu = new SaveMenuNavigation();
        IntPredicate occupied = slot -> slot == 3;
        assertEquals(1, menu.sourceFrame());
        menu.confirm(occupied);
        assertEquals(5, menu.sourceFrame());
        menu.adjust(1);
        assertEquals(8, menu.sourceFrame());
        menu.confirm(occupied);
        assertEquals(13, menu.sourceFrame());
        menu.confirm(occupied);
        assertEquals(8, menu.sourceFrame());
        menu.tap(245, 240, occupied);
        menu.adjust(-1);
        assertEquals(14, menu.sourceFrame());
        assertEquals(SaveMenuNavigation.Choice.EDIT_INITIALS, menu.confirm(occupied));
        assertEquals(17, menu.sourceFrame());
        for (char character : "rx? .10".toCharArray()) menu.type(character);
        assertEquals("RX .1", menu.initials());
        menu.backspace();
        menu.type('Z');
        assertEquals("RX .Z", menu.initials());
        assertEquals(SaveMenuNavigation.Choice.SAVE, menu.confirm(occupied));
        assertEquals(3, menu.slot());
        assertEquals(2, menu.sourceFrame());
        assertEquals(SaveMenuNavigation.Choice.CONTINUE, menu.confirm(occupied));
    }

    @Test
    public void soundsHandledArrowsEvenWhenTheSelectionStaysAtAnEdge() {
        SaveMenuNavigation menu = new SaveMenuNavigation();
        IntPredicate occupied = slot -> slot == 0;

        assertTrue(menu.adjust(-1));
        assertEquals(1, menu.sourceFrame());
        assertFalse(menu.move(1));
        menu.confirm(occupied);

        assertTrue(menu.move(-1));
        assertEquals(5, menu.sourceFrame());
        assertFalse(menu.adjust(-1));
        assertTrue(menu.adjust(1));
        assertFalse(menu.adjust(1));
        assertEquals(8, menu.sourceFrame());
        menu.adjust(-1);
        menu.confirm(occupied);

        assertTrue(menu.adjust(1));
        assertEquals(13, menu.sourceFrame());
        assertFalse(menu.move(-1));
        assertTrue(menu.adjust(-1));
        assertTrue(menu.adjust(-1));
        assertEquals(14, menu.sourceFrame());
        menu.confirm(occupied);
        assertFalse(menu.adjust(1));
        assertFalse(menu.move(1));
    }
}
