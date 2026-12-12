package com.genius.raidenx.sim;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Random;
import java.util.function.IntSupplier;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public final class StageOnePlasmaPurpleTest {
    private static final GameSimulation.Input FIRE = new GameSimulation.Input(false, false, false, false, true, false);

    @Test
    public void plasmaAndPurpleBombShareTheDetectorAndKeepThePriorBeamDamageAtRetirement() throws Exception {
        replay("plasma-purple");
    }

    @Test
    public void bothDetectorsReadPlasmaThenTheSameHomingFlightThenPurpleBomb() throws Exception {
        replay("plasma-homing-purple");
    }

    @Test
    public void redrawsTheBeamWithTheNewTargetAfterBothDetectorsRun() throws Exception {
        replay("plasma-lock-write");
    }

    private static void replay(String fixture) throws Exception {
        Path path = Path.of("reverse_engineering/reference/stage1-plasma-purple", fixture + ".json");
        if (!Files.isRegularFile(path)) path = Path.of("..").resolve(path);
        JsonValue capture = new JsonReader().parse(Files.readString(path));
        JsonValue trace = capture.require("trace");
        JsonValue anchor = rows(trace, 1, -1).get(0);
        int tick = anchor.getInt(1);
        JsonValue afterContact = rows(trace, 0, tick).get(0);
        JsonValue afterAward = rows(trace, 0, tick + 1).get(0);
        JsonValue afterRelease = rows(trace, 0, tick + 2).get(0);
        JsonValue firstBeamWrite = rows(trace, 6, -1).stream().findFirst().orElse(null);
        boolean homing = capture.getBoolean("homing");

        PlasmaRandom random = new PlasmaRandom();
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        GameSimulation game = constructor.newInstance(random);
        random.score = game::score;
        var secondary = homing ? WeaponInventory.Secondary.HOMING : WeaponInventory.Secondary.NONE;
        var weapons = new WeaponInventory.Snapshot(WeaponInventory.Primary.PLASMA, capture.getInt("plasma_level"),
                secondary, homing ? 1 : 0, 0);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 15, 1, 0, 0, weapons);
        field(GameSimulation.class, "timelineHeld").setBoolean(game, true);
        while (game.stageTick() < 220) game.tick(GameSimulation.Input.NONE);

        Method spawn = method(GameSimulation.class, "spawnEnemy", GameSimulation.EnemyType.class, double.class, double.class);
        List<GameSimulation.Enemy> satellites = new ArrayList<>();
        for (int slot = 1; slot <= anchor.getInt(7); slot++) {
            satellites.add((GameSimulation.Enemy) spawn.invoke(game, GameSimulation.EnemyType.SATELLITE, 50.0, 0.0));
        }
        for (int age = 0; age < 20; age++) game.tick(GameSimulation.Input.NONE);
        field(GameSimulation.class, "shipX").setDouble(game, anchor.getDouble(8));
        field(GameSimulation.class, "shipY").setDouble(game, 250);
        game.tick(FIRE);
        assertEquals(fixture + " held beam", 1, game.plasmaArcs().size());

        Field hp = field(GameSimulation.Enemy.class, "hp");
        Field originX = field(GameSimulation.Enemy.class, "originX");
        Field originY = field(GameSimulation.Enemy.class, "originY");
        Method weaponBounds = method(GameSimulation.Enemy.class, "weaponBounds");
        List<JsonValue> contactHits = rows(trace, 2, tick);
        assertEquals(satellites.size(), contactHits.size());
        field(GameSimulation.class, "score").setInt(game, contactHits.get(0).getInt(4));
        for (JsonValue hit : contactHits) {
            GameSimulation.Enemy enemy = satellites.get(hit.getInt(2) - 1);
            var bounds = (WeaponPatterns.Bounds) weaponBounds.invoke(enemy);
            originX.setDouble(enemy, originX.getDouble(enemy) + center(hit, 11, 13) - enemy.x() - bounds.centerX());
            originY.setDouble(enemy, originY.getDouble(enemy) + center(hit, 12, 14) - enemy.y() - bounds.centerY());
            hp.setDouble(enemy, hit.getDouble(3));
        }

        method(GameSimulation.class, "startBomb", GameSimulation.BombType.class).invoke(game, GameSimulation.BombType.PURPLE);
        var bomb = game.activeBombs().get(0);
        field(GameSimulation.Bomb.class, "frame").setInt(bomb, afterContact.getInt(2) - 1);
        GameSimulation.Projectile missile = null;
        if (homing) {
            // Keep the first member of the normal Homing volley and move its sibling outside the detector.
            List<GameSimulation.Projectile> volley = new ArrayList<>(game.projectiles());
            assertEquals(2, volley.size());
            missile = volley.get(0);
            field(GameSimulation.Projectile.class, "age").setInt(missile, rows(trace, 5, tick).get(0).getInt(8) - 3);
            field(GameSimulation.Projectile.class, "x").setDouble(missile, anchor.getDouble(18));
            field(GameSimulation.Projectile.class, "y").setDouble(missile, anchor.getDouble(19));
            field(GameSimulation.Projectile.class, "rotation").setDouble(missile, anchor.getDouble(20));
            field(GameSimulation.Projectile.class, "x").setDouble(volley.get(1), 280);
            field(GameSimulation.Projectile.class, "y").setDouble(volley.get(1), 250);
        }

        random.expect(contactHits, firstBeamWrite);
        game.tick(FIRE);
        random.assertConsumed();
        assertEquals(fixture + " damage score", afterContact.getInt(4), game.score());
        assertEquals(fixture + " Purple pose", afterContact.getInt(2), bomb.frame());
        assertEquals(fixture + " no award on impact", 0, eventCount(game, GameSimulation.Event.ENEMY_DESTROYED));
        assertTrue(fixture + " both detectors retained", game.enemies().containsAll(satellites));
        for (int i = 0; i < satellites.size(); i++) {
            assertEquals(fixture + " detector " + (i + 1), afterContact.getDouble(5 + i), hp.getDouble(satellites.get(i)), 0);
        }
        if (missile != null) {
            assertTrue(fixture + " Homing flight stays visible on contact", game.projectiles().contains(missile));
            assertEquals(fixture + " Homing cue deferred", 0, eventCount(game, GameSimulation.Event.HOMING_HIT));
        }

        if (firstBeamWrite != null) {
            assertEquals(tick + 1, firstBeamWrite.getInt(1));
            int sourceTarget = firstBeamWrite.getInt(4);
            assertTrue("the source wrote a lock from this contact", sourceTarget > 0);
            assertTrue("the redraw uses the target assigned by this contact", game.plasmaLocked());
            var arc = game.plasmaArcs().get(0);
            var target = satellites.get(sourceTarget - 1);
            var locks = (GameSimulation.Enemy[]) field(GameSimulation.class, "plasmaTargets").get(game);
            assertSame("the redraw picks the same satellite as the source", target, locks[0]);
            assertEquals(target.x(), arc.x(1), 0);
            assertEquals(target.y(), arc.y(1), 0);
            double sourceControlOffset = firstBeamWrite.getInt(3) + firstBeamWrite.getDouble(9) * 0.65 - 8;
            assertEquals((arc.x(0) + target.x()) / 4 + (arc.x(0) + sourceControlOffset) / 2, arc.x(0.5), 1e-9);
            return;
        }

        int defeated = capture.getInt("low_slot") - 1;
        int survivor = 1 - defeated;
        random.expect(rows(trace, 2, tick + 1), null);
        game.tick(GameSimulation.Input.NONE);
        random.assertConsumed();
        assertEquals(fixture + " award and following damage score", afterAward.getInt(4), game.score());
        assertEquals(fixture + " single defeat award", 1, eventCount(game, GameSimulation.Event.ENEMY_DESTROYED));
        assertFalse(fixture + " defeated detector retires", game.enemies().contains(satellites.get(defeated)));
        assertEquals(fixture + " survivor reads held Plasma damage", afterAward.getDouble(5 + survivor),
                hp.getDouble(satellites.get(survivor)), 0);
        if (missile != null) {
            assertFalse(fixture + " Homing flight resets after contact", game.projectiles().contains(missile));
            assertEquals(fixture + " one Homing cue on reset", 1, eventCount(game, GameSimulation.Event.HOMING_HIT));
        }

        random.expect(rows(trace, 2, tick + 2), null);
        game.tick(GameSimulation.Input.NONE);
        random.assertConsumed();
        assertEquals(fixture + " only Purple scores after release", afterRelease.getInt(4), game.score());
        assertEquals(fixture + " only Purple damages after release", afterRelease.getDouble(5 + survivor),
                hp.getDouble(satellites.get(survivor)), 0);
    }

    private static List<JsonValue> rows(JsonValue trace, int kind, int tick) {
        List<JsonValue> rows = new ArrayList<>();
        for (JsonValue row : trace) if (row.getInt(0) == kind && (tick < 0 || row.getInt(1) == tick)) rows.add(row);
        return rows;
    }

    private static double center(JsonValue row, int min, int max) {
        return (row.getDouble(min) + row.getDouble(max)) / 2;
    }

    private static long eventCount(GameSimulation game, GameSimulation.Event event) {
        return game.events().stream().filter(candidate -> candidate == event).count();
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Method method(Class<?> owner, String name, Class<?>... parameters) throws Exception {
        Method method = owner.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    private static final class PlasmaRandom extends Random {
        private final Deque<JsonValue> assignments = new ArrayDeque<>();
        private final Deque<Double> scores = new ArrayDeque<>();
        private IntSupplier score;
        private boolean replaying;
        private JsonValue beamWrite;

        private PlasmaRandom() {
            super(1);
        }

        private void expect(List<JsonValue> hits, JsonValue beamWrite) {
            replaying = true;
            this.beamWrite = beamWrite;
            for (JsonValue hit : hits) {
                assignments.addLast(hit);
                scores.addLast(hit.getDouble(9));
                scores.addLast(hit.getDouble(10));
            }
        }

        private void assertConsumed() {
            assertTrue("all source Plasma assignments were replayed", assignments.isEmpty());
            assertTrue("all source Plasma score draws were replayed", scores.isEmpty());
            assertNull("the source beam write was replayed", beamWrite);
            replaying = false;
        }

        @Override
        public int nextInt(int bound) {
            if (replaying && bound == WeaponPatterns.PLASMA_RANDOM_RANGE && beamWrite != null) {
                assertTrue("the source jitter follows both detectors", assignments.isEmpty() && scores.isEmpty());
                assertEquals("score at the source beam write", beamWrite.getInt(2), score.getAsInt());
                int jitter = beamWrite.getInt(3);
                beamWrite = null;
                return jitter;
            }
            if (replaying && bound == 4) {
                JsonValue hit = assignments.removeFirst();
                assertEquals("score entering source Plasma detector " + hit.getInt(2), hit.getInt(4), score.getAsInt());
                return hit.getInt(8);
            }
            return super.nextInt(bound);
        }

        @Override
        public double nextDouble() {
            return replaying ? scores.removeFirst() : super.nextDouble();
        }
    }
}
