package com.genius.raidenx;

import static org.junit.Assert.assertEquals;

import com.genius.raidenx.sim.GameSimulation;
import org.junit.Test;

public final class MenuBombBonusTest {
    @Test
    public void startsWithFiveBombsDuringAuthoredMenuWindows() {
        GameSimulation game = new GameSimulation(1);
        int[] frames = {49, 50, 60, 61, 1688, 1689, 1725, 1726, 2112, 2113, 2115, 2329};
        int[] bombs = {3, 5, 5, 3, 3, 5, 5, 3, 5, 3, 3, 3};
        for (int i = 0; i < frames.length; i++) {
            game.start(GameSimulation.Difficulty.NORMAL, MenuArtwork.grantsBombBonus(frames[i]));
            assertEquals("Menu frame " + frames[i], bombs[i], game.bombs());
        }
        game.start(GameSimulation.Difficulty.NORMAL);
        assertEquals(3, game.bombs());
    }
}
