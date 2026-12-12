package com.genius.raidenx.sim;

import java.lang.reflect.Field;
import org.junit.Test;

import static org.junit.Assert.*;

public final class StageOneBossTest {
    @Test public void turretTurnsBackFromTheSignedFlashAngle() throws Exception {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 15);
        for (int i = 0; i < 300 && !game.controlsEnabled(); i++) game.tick(GameSimulation.Input.NONE);
        // Match the reference boss1b trace with the player on the left.
        field("shipX").setDouble(game, 70);
        field("shipY").setDouble(game, 256);
        field("invulnerableTicks").setInt(game, 1000);
        var enter = GameSimulation.class.getDeclaredMethod("enterTimelineFrame", int.class);
        enter.setAccessible(true);
        enter.invoke(game, 108);
        enter.invoke(game, 109);
        var boss = game.enemies().stream().filter(e -> e.type() == GameSimulation.EnemyType.BOSS1B)
                .findFirst().orElseThrow();
        for (double[] row : new double[][] {{61, 3.31830294}, {120, -160.90182370}, {223, -158.22012664},
                {281, -2.68169706}, {282, 0}}) {
            int frame = (int) row[0];
            for (int i = 0; i < 300 && boss.positionFrame() < frame; i++) game.tick(GameSimulation.Input.NONE);
            assertEquals(frame, boss.positionFrame());
            assertEquals("frame " + frame, row[1], boss.rotation(), .00001);
        }
    }

    private static Field field(String name) throws Exception {
        Field field = GameSimulation.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
