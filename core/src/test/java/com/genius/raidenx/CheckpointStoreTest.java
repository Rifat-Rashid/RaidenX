package com.genius.raidenx;

import com.genius.raidenx.CheckpointStore.Checkpoint;
import com.genius.raidenx.sim.GameSimulation;
import com.genius.raidenx.sim.GameSimulation.Difficulty;
import com.genius.raidenx.sim.WeaponInventory;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class CheckpointStoreTest {
    @Test
    public void stageEntrySnapshotSurvivesChangesToTheLiveRun() {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(Difficulty.HARD, 6, 71290, 2, 0, 3, 5, 12,
                new WeaponInventory.Snapshot(WeaponInventory.Primary.PLASMA, 7,
                        WeaponInventory.Secondary.HOMING, 4, 2));
        Checkpoint saved = CheckpointStore.snapshot(game, game.stageNumber(), "RA. 8");
        game.start(Difficulty.EASY);

        String encoded = CheckpointStore.encode(saved);
        assertEquals("4,6,HARD,71290,2,0,3,5,12,RA. 8,PLASMA,7,HOMING,4,2", encoded);
        Checkpoint decoded = CheckpointStore.decode(encoded);
        GameSimulation restarted = restore(decoded);
        assertEquals(0, restarted.stageTick());
        assertEquals(encoded, CheckpointStore.encode(
                CheckpointStore.snapshot(restarted, restarted.stageNumber(), decoded.name)));
    }

    @Test
    public void restartingTheEndingFromItsEntryScoreAwardsTheMissionBonusOnce() {
        GameSimulation game = new GameSimulation(2);
        game.startFromCheckpoint(Difficulty.NORMAL, 8, 720, 3, 11, 2);
        String entry = CheckpointStore.encode(CheckpointStore.snapshot(game, game.stageNumber() + 1, ""));
        GameSimulation ending = restore(CheckpointStore.decode(entry));
        assertEquals(GameSimulation.Phase.ENDING, ending.phase());
        for (int i = 0; i < 3000; i++) ending.tick(GameSimulation.Input.NONE);
        assertEquals(2_000_720, ending.score());

        GameSimulation restarted = restore(CheckpointStore.decode(entry));
        assertEquals(720, restarted.score());
        for (int i = 0; i < 3000; i++) restarted.tick(GameSimulation.Input.NONE);
        assertEquals(ending.score(), restarted.score());
    }

    @Test
    public void preservesLegacySlotDefaultsAndBlankNames() {
        Checkpoint first = CheckpointStore.decode("1,7,HARD,720,2,11");
        assertEquals(1, first.mission);
        assertNull(first.name);
        Checkpoint second = CheckpointStore.decode("2,6,HARD,720,2,11,3");
        assertEquals(3, second.mission);
        assertNull(second.name);
        Checkpoint third = CheckpointStore.decode("3,5,HARD,720,2,11,1,4,8,");
        assertEquals("", third.name);
        assertEquals("4,5,HARD,720,2,11,1,4,8,,VULCAN,1,NONE,0,0", CheckpointStore.encode(third));
    }

    @Test
    public void ignoresMissingCorruptAndUnsupportedState() {
        assertNull(CheckpointStore.decode(null));
        assertNull(CheckpointStore.decode(""));
        assertNull(CheckpointStore.decode("5,7,HARD,720,2,11"));
        assertNull(CheckpointStore.decode("1,10,HARD,720,2,11"));
        assertNull(CheckpointStore.decode("1,7,HARD,-1,2,11"));
        assertNull(CheckpointStore.decode("2,7,HARD,720,2,11,not-a-number"));
        assertNull(CheckpointStore.decode("4,6,HARD,720,2,11,1,0,0,,PLASMA,7,HOMING,4"));
        assertNull(CheckpointStore.decode("4,6,HARD,720,2,11,1,0,0,,PLASMA,7,NONE,4,2"));
    }

    private static GameSimulation restore(Checkpoint saved) {
        GameSimulation game = new GameSimulation(3);
        game.startFromCheckpoint(saved.difficulty, saved.stage, saved.score, saved.bombs, saved.credits,
                saved.mission, saved.bombsUsed, saved.itemsCollected, saved.weapons);
        return game;
    }
}
