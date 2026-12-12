package com.genius.raidenx;

import com.badlogic.gdx.Input.Keys;
import java.util.Set;

/** The SWF menu controllers wait for every key they handle to be released. */
final class MenuKeyGate {
    enum Group {
        NONE(false, false), VERTICAL(false, true), HORIZONTAL(true, false), ALL(true, true);

        private final boolean horizontal;
        private final boolean vertical;

        Group(boolean horizontal, boolean vertical) {
            this.horizontal = horizontal;
            this.vertical = vertical;
        }

        boolean includes(int key) {
            return (this != NONE && (key == Keys.ENTER || key == Keys.SPACE))
                    || (horizontal && (key == Keys.LEFT || key == Keys.RIGHT))
                    || (vertical && (key == Keys.UP || key == Keys.DOWN));
        }

        boolean isHeld(Set<Integer> heldKeys, int except) {
            for (int key : heldKeys) {
                if (key != except && includes(key)) return true;
            }
            return false;
        }
    }

    private Group group = Group.NONE;
    private boolean waiting;

    boolean blocks(int key, Group activeGroup, Set<Integer> heldKeys) {
        if (group != activeGroup) {
            group = activeGroup;
            waiting = group.isHeld(heldKeys, key);
        }
        return waiting && group.includes(key);
    }

    void latch() { waiting = true; }

    void released(Group activeGroup, Set<Integer> heldKeys) {
        if (waiting || group != activeGroup) reset(activeGroup, heldKeys);
    }

    void reset(Group activeGroup, Set<Integer> heldKeys) {
        group = activeGroup;
        waiting = group.isHeld(heldKeys, Keys.UNKNOWN);
    }
}
