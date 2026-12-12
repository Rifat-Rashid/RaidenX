package com.genius.raidenx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.genius.raidenx.sim.WeaponInventory.Primary;
import java.util.Random;
import org.junit.Test;

public final class ShipDestructionTest {
    @Test
    public void advancesBothDebrisPulsesOnTheirFirstVisibleTick() {
        Random random = new Random() {
            @Override
            public double nextDouble() {
                return 0.25;
            }

            @Override
            public int nextInt(int bound) {
                assertEquals(26, bound);
                return 1;
            }
        };
        ShipDestruction destruction = new ShipDestruction(150, 180, Primary.PLASMA, 4, 20, 926, random);
        assertTrue(destruction.debris.isEmpty());
        assertEquals(180, destruction.y, 0);
        destruction.recordShutdownPosition(150, 175);
        assertEquals(175, destruction.y, 0);
        assertFalse(destruction.advance());
        assertEquals(16, destruction.debris.size());
        ShipDestruction.Debris first = destruction.debris.get(0);
        assertEquals(153.5, first.x, 0.001);
        assertEquals(175, first.y, 0.001);
        assertEquals(1, first.scaleX, 0.001);
        assertEquals(0.25, first.scaleY, 0.001);
        assertEquals(194 / 256f, first.opacity, 0);

        assertFalse(destruction.advance());
        assertEquals(32, destruction.debris.size());
        assertEquals(157, first.x, 0.001);
        assertEquals(153.5, destruction.debris.get(16).x, 0.001);
        assertEquals(175, destruction.debris.get(16).y, 0.001);
        while (!destruction.advance()) {
            assertTrue("Debris should leave the stage", destruction.age < 50);
        }
        assertTrue(destruction.age >= ShipDestruction.BURST_TICKS);
        assertTrue(destruction.debris.isEmpty());
    }
}
