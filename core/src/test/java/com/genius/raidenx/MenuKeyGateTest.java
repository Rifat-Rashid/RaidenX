package com.genius.raidenx;

import com.badlogic.gdx.Input.Keys;
import com.genius.raidenx.MenuKeyGate.Group;
import java.util.HashSet;
import java.util.Set;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MenuKeyGateTest {
    @Test
    public void confirmWaitsUntilAllMainMenuKeysAreReleased() {
        MenuKeyGate menu = new MenuKeyGate();
        Set<Integer> held = new HashSet<>();
        menu.reset(Group.VERTICAL, held);

        held.add(Keys.DOWN);
        assertFalse(menu.blocks(Keys.DOWN, Group.VERTICAL, held));
        menu.latch();
        held.add(Keys.ENTER);
        assertTrue(menu.blocks(Keys.ENTER, Group.VERTICAL, held));
        held.remove(Keys.DOWN);
        menu.released(Group.VERTICAL, held);
        held.add(Keys.UP);
        assertTrue(menu.blocks(Keys.UP, Group.VERTICAL, held));

        held.clear();
        menu.released(Group.VERTICAL, held);
        held.add(Keys.ENTER);
        assertFalse(menu.blocks(Keys.ENTER, Group.VERTICAL, held));
    }

    @Test
    public void horizontalLoadNavigationLatchesButVolumeArrowsStayIndependent() {
        MenuKeyGate menu = new MenuKeyGate();
        Set<Integer> held = new HashSet<>();
        menu.reset(Group.ALL, held);

        held.add(Keys.RIGHT);
        assertFalse(menu.blocks(Keys.RIGHT, Group.ALL, held));
        menu.latch();
        held.add(Keys.DOWN);
        assertTrue(menu.blocks(Keys.DOWN, Group.ALL, held));
        held.remove(Keys.RIGHT);
        menu.released(Group.ALL, held);
        held.add(Keys.SPACE);
        assertTrue(menu.blocks(Keys.SPACE, Group.ALL, held));

        menu.reset(Group.VERTICAL, held);
        held.add(Keys.LEFT);
        assertFalse(menu.blocks(Keys.LEFT, Group.VERTICAL, held));
        held.remove(Keys.DOWN);
        held.remove(Keys.SPACE);
        menu.released(Group.VERTICAL, held);
        held.add(Keys.ENTER);
        assertFalse(menu.blocks(Keys.ENTER, Group.VERTICAL, held));
    }

    @Test
    public void enteringResultsWhileAnArrowIsHeldStartsWaitingForItsRelease() {
        MenuKeyGate menu = new MenuKeyGate();
        Set<Integer> held = new HashSet<>();
        held.add(Keys.RIGHT);
        assertFalse(menu.blocks(Keys.RIGHT, Group.NONE, held));

        held.add(Keys.ENTER);
        assertTrue(menu.blocks(Keys.ENTER, Group.HORIZONTAL, held));
        held.clear();
        menu.released(Group.HORIZONTAL, held);
        held.add(Keys.ENTER);
        assertFalse(menu.blocks(Keys.ENTER, Group.HORIZONTAL, held));
    }
}
