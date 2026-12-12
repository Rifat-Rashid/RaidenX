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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public final class StageSevenRedAsteroidTest {
    @Test
    public void replaysLethalContactAndDefeatWithBothAttachmentOrders() throws Exception {
        replay("slot-1");
        replay("slot-1-lethal-roll-zero");
        replay("slot-2");
        replay("slot-2-followup-roll-zero");
    }

    @Test
    public void existingWeaponLocksDropTheAsteroidAsItsDefeatIsAwarded() throws Exception {
        GameSimulation game = new GameSimulation(1);
        startControlledStage(game, new WeaponInventory.Snapshot(WeaponInventory.Primary.PLASMA, 1,
                WeaponInventory.Secondary.HOMING, 1));
        var spawn = GameSimulation.class.getDeclaredMethod("spawnEnemy", GameSimulation.EnemyType.class, double.class, double.class);
        spawn.setAccessible(true);
        var defeated = (GameSimulation.Enemy) spawn.invoke(game, GameSimulation.EnemyType.ASTEROID, 190.0, 100.0);
        var survivor = (GameSimulation.Enemy) spawn.invoke(game, GameSimulation.EnemyType.ASTEROID, 130.0, 100.0);
        var originY = field(GameSimulation.Enemy.class, "originY");
        originY.setDouble(defeated, 100);
        originY.setDouble(survivor, 100);
        var width = field(GameSimulation.Enemy.class, "meteorWidth");
        width.setInt(defeated, 12);
        width.setInt(survivor, 24);

        var launch = GameSimulation.class.getDeclaredMethod("launchShot", GameSimulation.ProjectileType.class,
                WeaponPatterns.Shot.class, int.class, int.class);
        launch.setAccessible(true);
        WeaponPatterns.Shot pattern = WeaponPatterns.homing(1)[0];
        var reacquiring = (GameSimulation.Projectile) launch.invoke(game, GameSimulation.ProjectileType.HOMING, pattern, 1, 0);
        var steeringOnly = (GameSimulation.Projectile) launch.invoke(game, GameSimulation.ProjectileType.HOMING, pattern, 1, 1);
        Field tracked = field(GameSimulation.Projectile.class, "target");
        tracked.set(reacquiring, defeated);
        tracked.set(steeringOnly, defeated);
        field(GameSimulation.Projectile.class, "age").setInt(reacquiring, 8);
        field(GameSimulation.Projectile.class, "age").setInt(steeringOnly, 34);

        var plasmaTargets = (GameSimulation.Enemy[]) field(GameSimulation.class, "plasmaTargets").get(game);
        plasmaTargets[0] = defeated;
        plasmaTargets[3] = survivor;

        // Sprite 907 keeps its live targeting fields for the final contact callback, then clears them at the award.
        var hit = GameSimulation.class.getDeclaredMethod("applyContactDamage", GameSimulation.Enemy.class, double.class);
        hit.setAccessible(true);
        hit.invoke(game, defeated, 100.0);
        game.tick(GameSimulation.Input.NONE);
        assertSame("The asteroid still has its final live callback", defeated, tracked.get(reacquiring));
        double lastFacing = steeringOnly.rotation();
        game.tick(new GameSimulation.Input(false, false, false, false, true, false));
        assertEquals("The award ran while the burst was still visible", 70, game.score());
        assertTrue(game.enemies().contains(defeated));

        // Homing 1432 getdir reacquires a gone target. Its later getdir2 only moves on the current heading.
        assertSame("Homing can select another target as soon as the old asteroid scores", survivor, tracked.get(reacquiring));
        assertEquals("The steering-only phase stops following the old asteroid", lastFacing, steeringOnly.rotation(), 0);

        // Plasma 1465 repairs a remembered target whose xp was deleted, using the other valid lock.
        assertSame("Plasma repairs its lock without waiting for the burst to end", survivor, plasmaTargets[0]);
        assertEquals(survivor.x(), game.plasmaArcs().get(0).x(1), 0);
        assertEquals(survivor.y(), game.plasmaArcs().get(0).y(1), 0);
    }

    private static void replay(String name) throws Exception {
        Path path = Path.of("reverse_engineering/reference/stage7-red-asteroid", name + ".json");
        if (!Files.isRegularFile(path)) path = Path.of("..").resolve(path);
        JsonValue capture = new JsonReader().parse(Files.readString(path));
        int lowSlot = capture.getInt("low_slot");
        JsonValue trace = capture.require("trace");
        int firstTick = capture.getInt("lethal_tick");
        List<JsonValue> spawns = at(trace, 1, 0);
        List<JsonValue> firstRolls = at(trace, 2, firstTick);
        assertEquals(2, spawns.size());
        assertEquals(2, firstRolls.size());

        RecordedRolls random = new RecordedRolls();
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        GameSimulation game = constructor.newInstance(random);
        startControlledStage(game, WeaponInventory.Snapshot.NEW_GAME);

        var spawn = GameSimulation.class.getDeclaredMethod("spawnEnemy", GameSimulation.EnemyType.class, double.class, double.class);
        spawn.setAccessible(true);
        var bomb = GameSimulation.class.getDeclaredMethod("startBomb", GameSimulation.BombType.class);
        bomb.setAccessible(true);
        var target = GameSimulation.class.getDeclaredMethod("randomWeaponTarget");
        target.setAccessible(true);
        field(GameSimulation.class, "shipX").setDouble(game, 150);
        field(GameSimulation.class, "shipY").setDouble(game, 250);
        bomb.invoke(game, GameSimulation.BombType.RED);
        field(GameSimulation.Bomb.class, "frame").setInt(game.activeBombs().get(0), firstRolls.get(0).getInt(5) - 1);
        var originX = field(GameSimulation.Enemy.class, "originX");
        var originY = field(GameSimulation.Enemy.class, "originY");
        var hp = field(GameSimulation.Enemy.class, "hp");
        List<GameSimulation.Enemy> rocks = new ArrayList<>();
        for (JsonValue row : spawns) {
            int slot = row.getInt(2);
            JsonValue roll = firstRolls.stream().filter(candidate -> candidate.getInt(2) == slot).findFirst().orElseThrow();
            double x = roll.getDouble(9);
            double y = roll.getDouble(10);
            var rock = (GameSimulation.Enemy) spawn.invoke(game, GameSimulation.EnemyType.ASTEROID, x, y);
            originX.setDouble(rock, x);
            originY.setDouble(rock, y);
            hp.setDouble(rock, roll.getDouble(7));
            field(GameSimulation.Enemy.class, "meteorWidth").setInt(rock, (int) Math.round(row.getDouble(6) / 12) * 12);
            field(GameSimulation.Enemy.class, "horizontalSpeed").setDouble(rock, row.getDouble(9));
            field(GameSimulation.Enemy.class, "diveSpeed").setDouble(rock, row.getDouble(10));
            rocks.add(rock);
        }
        field(GameSimulation.class, "score").setInt(game, firstRolls.get(0).getInt(8));
        int duration = field(GameSimulation.class, "DEATH_TICKS").getInt(null);
        int start = field(GameSimulation.class, "SHIP_BLAST_START_AGE").getInt(null);
        field(GameSimulation.class, "deathTicks").setInt(game, duration - start + 1);
        random.targets = (List<?>) field(GameSimulation.class, "shipBlastTargets").get(game);
        random.game = game;
        random.rocks = rocks;
        random.hp = hp;

        int awardCount = 0;
        for (int tick = firstTick; tick <= firstTick + 20; tick++) {
            random.label = name + " at source tick " + tick;
            random.next = 0;
            random.rolls = at(trace, 2, tick);
            game.tick(GameSimulation.Input.NONE);
            assertEquals(random.label + " roll count", random.rolls.size(), random.next);
            assertEquals(random.label + " score", at(trace, 0, tick).get(0).getInt(4), game.score());
            List<JsonValue> awards = at(trace, 4, tick);
            long events = game.eventPositions().stream().filter(event -> event.event() == GameSimulation.Event.ENEMY_DESTROYED
                    && event.symbolId() == GameSimulation.EnemyType.ASTEROID.symbolId()).count();
            assertEquals(random.label + " award event", awards.size(), events);
            awardCount += awards.size();
            if (!awards.isEmpty()) {
                assertSame(random.label + " living asteroid remains targetable", rocks.get(2 - lowSlot), target.invoke(game));
                assertEquals(random.label + " expired asteroid leaves target pool", 1, random.lastBound);
            }
            for (JsonValue row : at(trace, 5, tick)) {
                GameSimulation.Enemy rock = rocks.get(row.getInt(2) - 1);
                assertEquals(random.label + " HP", row.getDouble(5), hp.getDouble(rock), 0);
                assertEquals(random.label + " anchor X", row.getDouble(7), originX.getDouble(rock), 0.051);
                assertEquals(random.label + " anchor Y", row.getDouble(8), originY.getDouble(rock), 0.051);
                if (row.getInt(3) == 17) assertFalse(random.label, game.enemies().contains(rock));
                else assertTrue(random.label, game.enemies().contains(rock));
                if (rock == rocks.get(lowSlot - 1)) {
                    assertEquals(random.label + " defeat pose", row.getInt(3), rock.asteroidDefeatFrame());
                }
            }
        }
        assertEquals(1, awardCount);
    }

    private static void startControlledStage(GameSimulation game, WeaponInventory.Snapshot loadout) throws Exception {
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 7, 0, 3, 15, 1, 0, 0, loadout);
        field(GameSimulation.class, "timelineHeld").setBoolean(game, true);
        for (int i = 0; i < 220; i++) game.tick(GameSimulation.Input.NONE);
        assertTrue(game.controlsEnabled());
        ((List<?>) field(GameSimulation.class, "enemies").get(game)).clear();
        field(GameSimulation.class, "meteorSpawnWait").setInt(game, 0);
        field(GameSimulation.class, "battleshipAsteroidPending").setBoolean(game, false);
    }

    private static List<JsonValue> at(JsonValue trace, int kind, int tick) {
        List<JsonValue> rows = new ArrayList<>();
        for (JsonValue row : trace) if (row.getInt(0) == kind && row.getInt(1) == tick) rows.add(row);
        return rows;
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class RecordedRolls extends Random {
        List<?> targets;
        GameSimulation game;
        List<GameSimulation.Enemy> rocks;
        Field hp;
        String label;
        List<JsonValue> rolls;
        int next;
        int lastBound;

        RecordedRolls() { super(1); }

        @Override
        public int nextInt(int bound) {
            lastBound = bound;
            if (targets == null || targets.isEmpty()) return super.nextInt(bound);
            assertTrue(label + " extra ship-explosion roll", next < rolls.size());
            JsonValue roll = rolls.get(next);
            GameSimulation.Enemy rock = rocks.get(roll.getInt(2) - 1);
            assertEquals(label, 8, bound);
            assertSame(label + " actor order", rock, targets.get(next++));
            assertEquals(label + " score before roll", roll.getInt(8), game.score());
            try {
                assertEquals(label + " HP before roll", roll.getDouble(7), hp.getDouble(rock), 0);
            } catch (IllegalAccessException failure) {
                throw new AssertionError(failure);
            }
            return roll.getInt(6);
        }
    }
}
