package com.genius.raidenx.sim;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public final class LaterStageRedBombTest {
    @Test
    public void matchesTheOriginalArmoredAerialAndOneHitCallbacksInStagesTwoThroughFour() throws Exception {
        replay(2, "", 35);
        replay(2, "-roll-one", 43);
        replay(3, "", 34);
        replay(4, "", 35);
    }

    @Test
    public void matchesTheOriginalCallbacksInStagesFiveThroughEight() throws Exception {
        for (int stage = 5; stage <= 8; stage++) {
            replay(stage, "", stage == 5 ? 88 : 91);
        }
    }

    private static void replay(int stage, String suffix, int lastSharedContact) throws Exception {
        Path capture = Path.of("reverse_engineering", "reference",
                (stage <= 4 ? "midstage" : "finalstage") + "-red-bomb", "stage-" + stage + suffix + ".json");
        if (!Files.isRegularFile(capture)) capture = Path.of("..").resolve(capture);
        JsonValue data = new JsonReader().parse(Files.readString(capture));
        for (int frame = 17; frame <= lastSharedContact; frame++) replayTick(stage, data, frame);
    }

    private static void replayTick(int stage, JsonValue data, int bombFrame) throws Exception {
        boolean midstage = stage <= 4;
        int wave = midstage ? data.require("trace").get(0).getInt(3) : data.getInt("wave");
        String label = "Stage " + stage + " wave " + wave + " red bomb frame " + bombFrame;
        int rollKind = midstage ? 2 : 3;
        int frameColumn = midstage ? 7 : 6;
        List<JsonValue> rolls = new ArrayList<>();
        List<JsonValue> hits = new ArrayList<>();
        for (JsonValue row : data.require("trace")) {
            int kind = row.getInt(0);
            if ((kind != rollKind && kind != rollKind + 1) || row.getInt(frameColumn) != bombFrame) continue;
            (kind == rollKind ? rolls : hits).add(row);
        }
        assertTrue(label, !rolls.isEmpty());
        assertEquals(label, rolls.size(), hits.size());

        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        var enterWave = GameSimulation.class.getDeclaredMethod("enterTimelineFrame", int.class);
        enterWave.setAccessible(true);
        var startBomb = GameSimulation.class.getDeclaredMethod("startBomb", GameSimulation.BombType.class);
        startBomb.setAccessible(true);
        var draw = new RecordedRolls(label, midstage, rolls);
        GameSimulation game = constructor.newInstance(draw);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, stage, 0, 3, 15);
        Field held = field(GameSimulation.class, "timelineHeld");
        held.setBoolean(game, true);
        for (int i = 0; i < 220; i++) game.tick(GameSimulation.Input.NONE);
        assertTrue(label, game.controlsEnabled());
        int firstAttachment = game.enemies().size();
        enterWave.invoke(game, wave);
        held.setBoolean(game, true);
        field(GameSimulation.class, "meteorSpawnWait").setInt(game, 0);
        List<GameSimulation.Enemy> actors = new ArrayList<>();
        for (JsonValue roll : rolls) {
            // Midstage records a zero-based attachment index. Finalstage records its SWF depth.
            int attachmentSlot = roll.getInt(2) - (midstage ? 0 : 1);
            actors.add(game.enemies().get(firstAttachment + attachmentSlot));
        }
        Field removed = field(GameSimulation.Enemy.class, "removed");
        for (GameSimulation.Enemy actor : game.enemies()) {
            if (!actors.contains(actor)) removed.setBoolean(actor, true);
        }
        // Register the authored detectors through the wave's normal entry before setting up the sampled contact.
        for (int i = 0; i < 21; i++) game.tick(GameSimulation.Input.NONE);
        // The trace samples only the actors' callbacks. Clear bullets fired during registration.
        ((List<?>) field(GameSimulation.class, "projectiles").get(game)).clear();
        game.enemyShotCasts.clear();
        startBomb.invoke(game, GameSimulation.BombType.RED);
        GameSimulation.Bomb bomb = game.activeBombs().get(0);
        assertEquals(label, GameSimulation.BombType.RED, bomb.type());
        var originX = field(GameSimulation.Enemy.class, "originX");
        var originY = field(GameSimulation.Enemy.class, "originY");
        var registered = field(GameSimulation.Enemy.class, "damageCallbackTick");
        var hp = field(GameSimulation.Enemy.class, "hp");
        int hpColumn = midstage ? 10 : 8;
        int scoreColumn = hpColumn + 1;
        for (int i = 0; i < actors.size(); i++) {
            GameSimulation.Enemy actor = actors.get(i);
            assertTrue(label + " detector registered for " + actor.type(), registered.getInt(actor) > 0);
            JsonValue hit = hits.get(i);
            double x = midstage ? 140 + i * 10 : (hit.getDouble(12) + hit.getDouble(14)) / 2;
            double y = midstage ? 120 : (hit.getDouble(13) + hit.getDouble(15)) / 2;
            originX.setDouble(actor, originX.getDouble(actor) + x - actor.x());
            originY.setDouble(actor, originY.getDouble(actor) + y - actor.y());
            if (draw.bound(i) == 8) hp.setDouble(actor, rolls.get(i).getDouble(hpColumn));
        }

        field(GameSimulation.Bomb.class, "frame").setInt(bomb, bombFrame - 1);
        field(GameSimulation.Bomb.class, "y").setDouble(bomb, 250);
        field(GameSimulation.class, "score").setInt(game, rolls.get(0).getInt(scoreColumn));
        int duration = field(GameSimulation.class, "DEATH_TICKS").getInt(null);
        int start = field(GameSimulation.class, "SHIP_BLAST_START_AGE").getInt(null);
        field(GameSimulation.class, "deathTicks").setInt(game, duration - start + 1);
        draw.game = game;
        draw.actors = actors;
        draw.targets = (List<?>) field(GameSimulation.class, "shipBlastTargets").get(game);
        draw.hp = hp;
        game.tick(GameSimulation.Input.NONE);
        assertEquals(label + " roll count", rolls.size(), draw.next);
        for (int i = 0; i < actors.size(); i++) {
            JsonValue hit = hits.get(i);
            assertEquals(label + " matching actor", rolls.get(i).getInt(2), hit.getInt(2));
            if (draw.bound(i) == 8) {
                assertEquals(label + " HP after red contact", hit.getDouble(midstage ? 11 : 10), hp.getDouble(actors.get(i)), 0);
            } else {
                assertTrue(label + " one-hit defeat queued",
                        field(GameSimulation.Enemy.class, "pendingTimelineDeath").getBoolean(actors.get(i)));
            }
        }
        assertEquals(label + " score after red contacts", hits.get(hits.size() - 1).getInt(midstage ? 12 : 11), game.score());
        if (stage == 2 && bombFrame == 17) {
            // The Tank2Z's next roll precedes the Box's 300-point defeat callback.
            JsonValue snapshot = null;
            rolls.clear();
            for (JsonValue row : data.require("trace")) {
                if (row.getInt(1) != hits.get(0).getInt(1) + 1) continue;
                if (row.getInt(0) == 2) rolls.add(row);
                if (row.getInt(0) == 0) snapshot = row;
            }
            assertEquals(label + " Tank2Z remains active", 1, rolls.size());
            assertNotNull(label + " next-tick source snapshot", snapshot);
            draw.next = 0;
            game.tick(GameSimulation.Input.NONE);
            assertEquals(label + " next-tick roll count", 1, draw.next);
            assertEquals(label + " next-tick score with Box award", snapshot.getInt(7), game.score());
            assertTrue(label + " Box removed", removed.getBoolean(actors.get(1)));
        }
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class RecordedRolls extends Random {
        private final String label;
        private final boolean midstage;
        private final List<JsonValue> rolls;
        private GameSimulation game;
        private List<GameSimulation.Enemy> actors;
        private List<?> targets;
        private Field hp;
        private int next;

        RecordedRolls(String label, boolean midstage, List<JsonValue> rolls) {
            super(1);
            this.label = label;
            this.midstage = midstage;
            this.rolls = rolls;
        }

        int bound(int index) { return midstage ? rolls.get(index).getInt(8) : 8; }

        @Override
        public int nextInt(int bound) {
            if (targets == null || targets.isEmpty() || bound != 8 && bound != 16) return super.nextInt(bound);
            assertTrue(label + " extra explosion roll", next < rolls.size());
            JsonValue roll = rolls.get(next);
            assertEquals(label, bound(next), bound);
            GameSimulation.Enemy actor = actors.get(next);
            GameSimulation.Enemy actual = (GameSimulation.Enemy) targets.get(next++);
            assertSame(label + " actor order, expected " + actor.type() + " but ran " + actual.type(), actor, actual);
            assertEquals(label + " score before " + actor.type() + " roll", roll.getInt(midstage ? 11 : 9), game.score());
            if (bound == 8) {
                try {
                    assertEquals(label + " HP before roll", roll.getDouble(midstage ? 10 : 8), hp.getDouble(actor), 0);
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
            }
            return roll.getInt(midstage ? 9 : 7);
        }
    }
}
