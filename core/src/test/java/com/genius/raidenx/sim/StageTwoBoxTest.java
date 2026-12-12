package com.genius.raidenx.sim;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class StageTwoBoxTest {
    @Test
    public void aBoxAwardsItsMedalOnTheTickAfterTheBombContact() throws Exception {
        Path path = Path.of("reverse_engineering", "reference", "stage2-box", "trace.json");
        if (!Files.isRegularFile(path)) path = Path.of("..").resolve(path);
        JsonValue trace = new JsonReader().parse(Files.readString(path)).require("trace");
        JsonValue hit = null;
        JsonValue award = null;
        for (JsonValue row : trace) {
            if (row.getInt(0) == 1) hit = row;
            if (row.getInt(0) == 2) award = row;
        }
        assertNotNull(hit);
        assertNotNull(award);

        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 2, 0, 3, 15);
        var held = GameSimulation.class.getDeclaredField("timelineHeld");
        held.setAccessible(true);
        held.setBoolean(game, true);
        var spawn = GameSimulation.class.getDeclaredMethod("spawnEnemy", GameSimulation.EnemyType.class,
                double.class, double.class);
        spawn.setAccessible(true);
        spawn.invoke(game, GameSimulation.EnemyType.BOX, hit.getDouble(5), -14);
        game.tick(GameSimulation.Input.NONE);
        game.tick(new GameSimulation.Input(false, false, false, false, false, true));
        while (game.stageTick() < hit.getInt(1)) game.tick(GameSimulation.Input.NONE);

        assertEquals(hit.getInt(2), game.activeBombs().get(0).frame());
        assertEquals("Bomb contact precedes the box award", hit.getInt(4), game.score());
        assertTrue(game.pickups().isEmpty());
        assertEquals(1, game.enemies().size());

        game.tick(GameSimulation.Input.NONE);
        assertEquals(award.getInt(1), game.stageTick());
        assertEquals(award.getInt(4), game.score());
        assertEquals(1, game.pickups().size());
        GameSimulation.Pickup medal = game.pickups().get(0);
        assertEquals(award.getDouble(5), medal.x(), 0.001);
        assertEquals(award.getDouble(6), medal.y(), 0.001);
        assertEquals("The newly attached medal has not moved yet", 0, medal.age());
    }
}
