package com.genius.raidenx.sim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import java.util.Random;
import org.junit.Test;

public class ContactGridTest {
    @Test public void retainsTouchingEdgesPreviousPositionAndOverflowInSlotOrder() {
        ContactGrid grid = new ContactGrid();
        grid.reset(66);
        ContactBounds current = new ContactBounds(), previous = new ContactBounds();
        current.set(32.01, -159.99, 0, 0, true);
        previous.set(20, 1200, 5, 6, true);
        grid.add(63, previous, null);
        grid.add(3, current, previous);
        current.set(31.99, -160.01, 0, 0, true);
        grid.select(current, previous);
        for (int slot : new int[] {3, 63, 64, 65, -1}) assertEquals(slot, grid.next());
        grid.reset(1);
        grid.select(current, previous);
        assertEquals(-1, grid.next());
    }

    @Test public void neverRejectsAnExactContactAcrossPortraitAndOffscreenCoordinates() {
        Random random = new Random(165);
        ContactGrid grid = new ContactGrid();
        ContactBounds[] slots = new ContactBounds[80];
        for (int i = 0; i < slots.length; i++) slots[i] = new ContactBounds();
        for (int trial = 0; trial < 500; trial++) {
            grid.reset(slots.length);
            for (int i = 0; i < slots.length; i++) {
                slots[i].set(random.nextDouble() * 500 - 100, random.nextDouble() * 1800 - 650,
                        random.nextDouble() * 90, random.nextDouble() * 120, true);
                grid.add(i, slots[i], null);
            }
            ContactBounds target = slots[trial % slots.length];
            grid.select(target, null);
            int next = grid.next();
            for (int i = 0; i < slots.length; i++) {
                if (slots[i].overlaps(target)) assertTrue(i == next);
                if (i == next) next = grid.next();
            }
            assertEquals(-1, next);
        }
    }
}
