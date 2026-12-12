package com.genius.raidenx;

import com.badlogic.gdx.Input.Keys;
import java.util.HashSet;
import java.util.Set;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SaveNameKeysTest {
    @Test
    public void newCellIgnoresOverlappingHardwareKeysUntilTheyRelease() {
        Set<Integer> held = new HashSet<>();
        held.add(Keys.A);
        assertTrue(SaveNameKeys.acceptsPress(Keys.A, held));
        assertEquals('A', SaveNameKeys.character(Keys.A));

        held.add(Keys.B);
        assertFalse(SaveNameKeys.acceptsPress(Keys.B, held));
        held.remove(Keys.A);
        held.add(Keys.BACKSPACE);
        assertFalse(SaveNameKeys.acceptsPress(Keys.BACKSPACE, held));

        held.clear();
        held.add(Keys.B);
        assertTrue(SaveNameKeys.acceptsPress(Keys.B, held));
    }

    @Test
    public void consumesHardwareCharacterCallbacksButKeepsImeText() {
        SaveNameKeys editor = new SaveNameKeys();
        Set<Integer> held = new HashSet<>();
        held.add(Keys.R);
        assertTrue(editor.consumesTyped('r', held));
        assertTrue(editor.consumesTyped('R', held));

        held.remove(Keys.R);
        editor.release(Keys.R, true);
        assertTrue(editor.consumesTyped('r', held));
        assertFalse(editor.consumesTyped('r', held));
        assertFalse(editor.consumesTyped('.', held));
        assertFalse(editor.consumesTyped(' ', held));
        assertFalse(editor.consumesTyped('8', held));
    }

    @Test
    public void backsTheAuthoredCellReleasePredicateWithLibgdxKeyCodes() {
        assertFalse(SaveNameKeys.acceptsPress(Keys.A, Set.of(Keys.A, Keys.ENTER)));
        assertFalse(SaveNameKeys.acceptsPress(Keys.A, Set.of(Keys.A, Keys.SPACE)));
        assertFalse(SaveNameKeys.acceptsPress(Keys.A, Set.of(Keys.A, Keys.NUM_0)));
        assertTrue(SaveNameKeys.acceptsPress(Keys.A, Set.of(Keys.A, Keys.NUMPAD_DOT)));
        assertEquals('.', SaveNameKeys.character(Keys.NUMPAD_DOT));
    }
}
