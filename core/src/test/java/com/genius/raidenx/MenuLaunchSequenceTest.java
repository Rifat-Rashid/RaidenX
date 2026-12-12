package com.genius.raidenx;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MenuLaunchSequenceTest {
    @Test
    public void carrierLeavesThePhoneAfterItsAuthoredPositionsEnd() throws Exception {
        var path = java.nio.file.Path.of("assets/gfx/launcher-y.txt");
        if (!java.nio.file.Files.exists(path)) path = java.nio.file.Path.of("core").resolve(path);
        int[] positions = java.nio.file.Files.readAllLines(path).stream().mapToInt(Integer::parseInt).toArray();
        assertEquals(135, positions.length);
        for (int tick = 0; tick < positions.length; tick++) {
            assertEquals(positions[tick] / 20f, PortraitLaunch.carrierY(positions, tick), 0);
        }
        // The visible nose is 140 game units above the placement pivot.
        assertEquals(350f, PortraitLaunch.carrierY(positions, 134) - 140, 0);
        float speed = PortraitLaunch.carrierY(positions, 134) - PortraitLaunch.carrierY(positions, 133);
        for (int tick = 135; tick < 165; tick++) {
            float delta = PortraitLaunch.carrierY(positions, tick) - PortraitLaunch.carrierY(positions, tick - 1);
            assertTrue(delta > speed && delta - speed < 0.3f);
            speed = delta;
        }
        assertTrue(PortraitLaunch.carrierY(positions, 164) - 140 > 700);
    }

    @Test
    public void newGameHoldsTheMenuFor36TicksBeforeTheMosaic() {
        MenuLaunchSequence launch = new MenuLaunchSequence(270);
        for (int tick = 0; tick < 36; tick++) {
            assertEquals(270, launch.sceneryFrame());
            assertEquals(tick + 2, launch.confirmFrame());
            assertEquals(0, launch.mosaicFrame());
            assertFalse(launch.advance(1f / 60));
        }
        checkMosaic(launch);
    }

    @Test
    public void loadingOrRestartingGoesStraightToTheMosaic() {
        checkMosaic(new MenuLaunchSequence(0));
    }

    @Test
    public void delayedAtlasPageKeepsTheVisibleFlyByFrameAndItsBombWindow() {
        MenuLaunchSequence launch = MenuLaunchSequence.newGame(59, 67);
        assertEquals(59, launch.sceneryFrame());
        assertTrue(launch.grantsBombBonus());
        assertFalse(launch.advance(35f / 60));
        assertEquals(59, launch.sceneryFrame());

        launch = MenuLaunchSequence.newGame(48, 53);
        assertEquals(48, launch.sceneryFrame());
        assertFalse(launch.grantsBombBonus());

        launch = MenuLaunchSequence.newGame(-1, 53);
        assertEquals(53, launch.sceneryFrame());
        assertTrue(launch.grantsBombBonus());
    }

    private static void checkMosaic(MenuLaunchSequence launch) {
        for (int tick = 0; tick < 83; tick++) {
            assertEquals(0, launch.confirmFrame());
            assertEquals(Math.min(tick + 2, 25), launch.mosaicFrame());
            if (tick < 82) assertFalse(launch.advance(1f / 60));
        }
        assertTrue(launch.advance(1f / 60));
    }
}
