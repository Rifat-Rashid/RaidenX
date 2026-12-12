package com.genius.raidenx;

import com.badlogic.gdx.Input.Keys;
import java.util.Set;

/** Each new SWF initials cell waits for the previous hardware keys to come up. */
final class SaveNameKeys {
    private char releasedCharacter;

    static char character(int key) {
        if (key >= Keys.A && key <= Keys.Z) return (char) ('A' + key - Keys.A);
        if (key >= Keys.NUM_0 && key <= Keys.NUM_9) return (char) ('0' + key - Keys.NUM_0);
        if (key >= Keys.NUMPAD_0 && key <= Keys.NUMPAD_9) return (char) ('0' + key - Keys.NUMPAD_0);
        if (key == Keys.SPACE) return ' ';
        if (key == Keys.PERIOD || key == Keys.NUMPAD_DOT) return '.';
        if (key == Keys.BACKSPACE) return '\b';
        return 0;
    }

    static boolean acceptsPress(int key, Set<Integer> heldKeys) {
        for (int held : heldKeys) {
            if (held == key) continue;
            char character = character(held);
            // The cell controller's release condition excludes the decimal key.
            if (held == Keys.ENTER || (character != 0 && character != '.')) return false;
        }
        return true;
    }

    void release(int key, boolean characterArrivesAfterRelease) {
        if (characterArrivesAfterRelease) releasedCharacter = character(key);
    }

    void reset() {
        releasedCharacter = 0;
    }

    /** Consume LibGDX's companion event and leave standalone IME text available. */
    boolean consumesTyped(char value, Set<Integer> heldKeys) {
        char typed = Character.toUpperCase(value);
        boolean pairedRelease = releasedCharacter != 0 && typed == releasedCharacter;
        reset();
        if (pairedRelease) return true;
        for (int held : heldKeys) {
            char pending = character(held);
            if (pending != 0 && typed == pending) return true;
        }
        return false;
    }
}
