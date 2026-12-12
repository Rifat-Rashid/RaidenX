package com.genius.raidenx.sim;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Random;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public final class StageOneRedBombTest {
    @Test
    public void interleavesEachTankRollWithTheSurvivingRedBombContact() throws Exception {
        replayContacts("trace.json", 74);
    }

    @Test
    public void matchesTheFlyerRamTraceThroughTheBombExpiryAndCreditDebit() throws Exception {
        replayContacts("flyer-ram.json", 81);
    }

    @Test
    public void centersDuringPauseAndResumesWithTheRemainingRelativeOffsets() throws Exception {
        JsonValue trace = readTrace("paused.json");
        GameSimulation game = new GameSimulation(1);
        launchRedBomb(game, 250);
        int pausedFrame = 0;
        int compared = 0;
        for (JsonValue row : trace) {
            if (row.getInt(0) != 0) continue;
            int frame = row.getInt(4);
            if (row.getInt(18) == 1) {
                if (pausedFrame == 0) {
                    pausedFrame = frame;
                    while (game.activeBombs().get(0).frame() < frame) game.tick(GameSimulation.Input.NONE);
                    game.centerRedBombShake();
                }
                assertEquals(frame, game.activeBombs().get(0).frame());
                assertEquals(0, game.redBombShakeX());
            } else if (pausedFrame > 0 && frame > pausedFrame && frame <= 33) {
                // The original observer reads root X before the current frame action.
                assertEquals(frame - 1, game.activeBombs().get(0).frame());
                assertEquals("before source frame " + frame, row.getInt(5), game.redBombShakeX());
                game.tick(GameSimulation.Input.NONE);
                compared++;
            }
        }
        assertEquals(10, pausedFrame);
        assertEquals(23, compared);
    }

    private static void replayContacts(String filename, int expectedTicks) throws Exception {
        JsonValue trace = readTrace(filename);
        ArrayDeque<JsonValue> rolls = new ArrayDeque<>();
        for (JsonValue row : trace) {
            if (row.getInt(0) == 1) rolls.add(row);
        }
        int firstRollTick = rolls.element().getInt(1);
        JsonValue anchor = null;
        for (JsonValue row : trace) {
            if (row.getInt(0) == 0 && row.getInt(1) == firstRollTick - 1) anchor = row;
        }
        assertNotNull(anchor);
        var random = new RecordedDraws(rolls);
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        GameSimulation game = constructor.newInstance(random);
        launchRedBomb(game, anchor.getDouble(8));
        while (game.activeBombs().get(0).frame() < anchor.getInt(4)) game.tick(GameSimulation.Input.NONE);

        var spawn = GameSimulation.class.getDeclaredMethod("spawnEnemy", GameSimulation.EnemyType.class,
                double.class, double.class);
        spawn.setAccessible(true);
        var tanks = List.of(
                (GameSimulation.Enemy) spawn.invoke(game, GameSimulation.EnemyType.GTANK, anchor.getDouble(14),
                        anchor.getDouble(15)),
                (GameSimulation.Enemy) spawn.invoke(game, GameSimulation.EnemyType.GTANK, anchor.getDouble(16),
                        anchor.getDouble(17)));
        Field hp = field(GameSimulation.Enemy.class, "hp");
        Field frame = field(GameSimulation.Enemy.class, "frame");
        Field originY = field(GameSimulation.Enemy.class, "originY");
        Field y = field(GameSimulation.Enemy.class, "y");
        for (int index = 0; index < tanks.size(); index++) {
            hp.setDouble(tanks.get(index), anchor.getDouble(12 + index));
            frame.setInt(tanks.get(index), 18);
            double sourceY = anchor.getDouble(15 + index * 2);
            originY.setDouble(tanks.get(index), sourceY);
            y.setDouble(tanks.get(index), sourceY);
        }
        field(GameSimulation.class, "score").setInt(game, anchor.getInt(10));
        field(GameSimulation.class, "bombs").setInt(game, anchor.getInt(9));
        int duration = field(GameSimulation.class, "DEATH_TICKS").getInt(null);
        int firstRollAge = field(GameSimulation.class, "SHIP_BLAST_START_AGE").getInt(null);
        field(GameSimulation.class, "deathTicks").setInt(game, duration - firstRollAge + 1);
        random.game = game;
        random.tanks = tanks;
        random.targets = (List<?>) field(GameSimulation.class, "shipBlastTargets").get(game);
        random.hp = hp;

        int sampledTicks = 0;
        for (JsonValue row : trace) {
            if (row.getInt(0) != 0 || row.getInt(1) <= anchor.getInt(1)) continue;
            random.tick = row.getInt(1);
            game.tick(GameSimulation.Input.NONE);
            String label = "source tick " + random.tick;
            int bombFrame = row.getInt(4);
            if (bombFrame == 1) {
                assertTrue(label + " red bomb has expired", game.activeBombs().isEmpty());
            } else {
                GameSimulation.Bomb bomb = game.activeBombs().get(0);
                assertEquals(label + " bomb frame", bombFrame, bomb.frame());
                assertEquals(label + " anchor X", row.getDouble(7), bomb.x(), 0);
                assertEquals(label + " anchor Y", row.getDouble(8), bomb.y(), 0);
            }
            assertEquals(label + " bomb stock", row.getInt(9), game.bombs());
            assertEquals(label + " score", row.getInt(10), game.score());
            assertEquals(label + " credit", row.getInt(11), game.credits());
            for (int index = 0; index < tanks.size(); index++) {
                assertEquals(label + " tank " + (index + 1) + " HP", row.getDouble(12 + index),
                        hp.getDouble(tanks.get(index)), 0);
            }
            sampledTicks++;
        }
        assertEquals(expectedTicks, sampledTicks);
        assertTrue("All recorded rolls were used", rolls.isEmpty());
    }

    private static void launchRedBomb(GameSimulation game, double y) throws Exception {
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 15);
        while (game.stageTick() < 219) game.tick(GameSimulation.Input.NONE);
        field(GameSimulation.class, "timelineHeld").setBoolean(game, true);
        field(GameSimulation.class, "shipY").setDouble(game, y);
        game.tick(new GameSimulation.Input(false, false, false, false, false, true));
        game.tick(GameSimulation.Input.NONE);
        assertEquals(GameSimulation.BombType.RED, game.activeBombs().get(0).type());
    }

    private static JsonValue readTrace(String filename) throws Exception {
        Path trace = Path.of("reverse_engineering", "reference", "stage1-red-bomb", filename);
        if (!Files.isRegularFile(trace)) trace = Path.of("..").resolve(trace);
        return new JsonReader().parse(Files.readString(trace)).require("trace");
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class RecordedDraws extends Random {
        final ArrayDeque<JsonValue> rolls;
        GameSimulation game;
        List<GameSimulation.Enemy> tanks;
        List<?> targets;
        Field hp;
        int tick;
        int drawsOnTick;
        int previousTick;

        RecordedDraws(ArrayDeque<JsonValue> rolls) {
            super(1);
            this.rolls = rolls;
        }

        @Override
        public int nextInt(int bound) {
            if (targets == null || targets.isEmpty()) return super.nextInt(bound);
            if (tick != previousTick) {
                previousTick = tick;
                drawsOnTick = 0;
            }
            JsonValue row = rolls.remove();
            assertEquals("ship explosion draw bound", 8, bound);
            assertEquals("ship explosion draw tick", row.getInt(1), tick);
            GameSimulation.Enemy tank = tanks.get(row.getInt(2) - 1);
            assertSame("tank attachment slot", tank, targets.get(drawsOnTick++));
            assertEquals("score before tank " + row.getInt(2) + " on source tick " + tick, row.getInt(7), game.score());
            try {
                assertEquals("HP before the roll on source tick " + tick, row.getDouble(6), hp.getDouble(tank), 0);
            } catch (IllegalAccessException failure) {
                throw new AssertionError(failure);
            }
            return row.getInt(5);
        }
    }
}
