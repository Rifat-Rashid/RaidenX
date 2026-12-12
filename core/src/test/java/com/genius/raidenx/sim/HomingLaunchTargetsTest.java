package com.genius.raidenx.sim;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public final class HomingLaunchTargetsTest {
    private static final GameSimulation.Input FIRE = new GameSimulation.Input(false, false, false, false, true, false);

    @Test
    public void reproducesTheOriginalTargetDistributionAndDrawOrder() throws Exception {
        for (String fixture : List.of("l1-r0", "l1-r1", "l1-r2", "l1-r6", "l2-r3", "l3-r4", "l4-r7")) replay(fixture);
    }

    @Test
    public void launchReadsTheLiveRosterAfterTheControllerDraw() throws Exception {
        replay("l2-r4-to3");
        replay("l1-r6-to3");
    }

    @Test
    public void levelFourAlternatesGroupsWithFireHeldOrInterrupted() throws Exception {
        replayCycle(0);
        replayCycle(3);
        replayCycle(10);
    }

    private static void replayCycle(int missedChecks) throws Exception {
        JsonValue source = capture("homing-cycle", "hold-" + missedChecks);
        var game = new GameSimulation(1L);
        var weapons = new WeaponInventory.Snapshot(WeaponInventory.Primary.VULCAN, 0, WeaponInventory.Secondary.HOMING, 4);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 15, 1, 0, 0, weapons);
        field(GameSimulation.class, "timelineHeld").setBoolean(game, true);
        while (game.stageTick() < 220) game.tick(GameSimulation.Input.NONE);

        List<Integer> groups = new ArrayList<>();
        List<Integer> offsets = new ArrayList<>();
        int first = -1;
        int resumed = 0;
        for (JsonValue row : source.require("trace")) {
            if (row.getInt(0) != 1) continue;
            if (first < 0) first = row.getInt(1);
            int offset = row.getInt(1) - first;
            if (groups.size() == 1) resumed = offset;
            groups.add(row.getInt(2));
            offsets.add(offset);
        }

        Field group = field(GameSimulation.Projectile.class, "group");
        List<Integer> observedGroups = new ArrayList<>();
        List<Integer> observedOffsets = new ArrayList<>();
        for (int tick = 0; tick <= offsets.get(offsets.size() - 1); tick++) {
            game.tick(missedChecks == 0 || tick == 0 || tick >= resumed ? FIRE : GameSimulation.Input.NONE);
            int launched = 0;
            for (var missile : game.projectiles()) {
                if (missile.type() != GameSimulation.ProjectileType.HOMING || missile.age() != 1) continue;
                if (launched++ == 0) {
                    observedGroups.add(group.getInt(missile));
                    observedOffsets.add(tick);
                }
            }
            if (launched != 0) assertEquals("Missiles launched on tick " + tick, 4, launched);
        }
        assertEquals("Group sequence after " + missedChecks + " missed checks", groups, observedGroups);
        assertEquals("Launch ticks after " + missedChecks + " missed checks", offsets, observedOffsets);
    }

    private static void replay(String fixture) throws Exception {
        JsonValue source = capture("homing-targets", fixture);
        int level = source.getInt("level");
        int size = level == 1 ? 2 : 4;
        var draws = new RecordedRandom(fixture);
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        GameSimulation game = constructor.newInstance(draws);
        var weapons = new WeaponInventory.Snapshot(WeaponInventory.Primary.VULCAN, 0, WeaponInventory.Secondary.HOMING, level);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 15, 1, 0, 0, weapons);
        field(GameSimulation.class, "timelineHeld").setBoolean(game, true);
        while (game.stageTick() < 220) game.tick(GameSimulation.Input.NONE);
        Method spawn = method("spawnEnemy", GameSimulation.EnemyType.class, double.class, double.class);
        List<GameSimulation.Enemy> roster = new ArrayList<>();
        for (int index = 0; index < source.getInt("roster"); index++) {
            roster.add((GameSimulation.Enemy) spawn.invoke(game, GameSimulation.EnemyType.SATELLITE, 50.0 + 24 * index, -200.0));
        }
        JsonValue nextRoster = source.require("next_roster");
        Field target = field(GameSimulation.Projectile.class, "target");
        int firstTick = -1;
        int elapsed = 0;
        for (JsonValue row : source.require("trace")) {
            if (row.getInt(0) == 1) {
                if (firstTick < 0) firstTick = row.getInt(1);
                draws.expect(row.getInt(3) - size + 1, row.getInt(4));
            } else if (row.getInt(0) == 2 && level > 1 && row.getInt(3) < size && !row.get(4).isNull()) {
                draws.expect(row.getInt(3), row.getInt(4));
            }
        }
        assertTrue(fixture + " source controller dispatched", firstTick >= 0);
        draws.recording = true;
        if (!nextRoster.isNull()) {
            method("fireHomingGroup", int.class, int.class).invoke(game, level, 0);
            List<?> actors = (List<?>) field(GameSimulation.class, "enemies").get(game);
            actors.subList(nextRoster.asInt(), actors.size()).clear();
        }
        GameSimulation.Input input = nextRoster.isNull() ? FIRE : GameSimulation.Input.NONE;
        for (JsonValue row : source.require("trace")) {
            if (row.getInt(0) != 2) continue;
            int offset = row.getInt(1) - firstTick;
            while (elapsed <= offset) {
                game.tick(input);
                elapsed++;
            }
            int slot = row.getInt(2);
            Object expected = row.get(4).isNull() ? null : roster.get(row.getInt(4));
            var missiles = game.projectiles().stream().filter(shot -> shot.type() == GameSimulation.ProjectileType.HOMING)
                    .toArray(GameSimulation.Projectile[]::new);
            assertTrue(fixture + " missile slot " + slot, missiles.length >= slot);
            var missile = missiles[slot - 1];
            assertEquals(fixture + " heading for slot " + slot, row.getDouble(5), missile.rotation(), 1e-9);
            assertSame(fixture + " target for slot " + slot, expected, target.get(missile));
        }
        assertTrue(fixture + " source draws consumed", draws.pending.isEmpty());
    }

    private static JsonValue capture(String folder, String name) throws Exception {
        Path path = Path.of("reverse_engineering", "reference", folder, name + ".json");
        if (!Files.isRegularFile(path)) path = Path.of("..").resolve(path);
        return new JsonReader().parse(Files.readString(path));
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Method method(String name, Class<?>... parameters) throws Exception {
        Method method = GameSimulation.class.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    private static final class RecordedRandom extends Random {
        private final String fixture;
        private final ArrayDeque<int[]> pending = new ArrayDeque<>();
        private boolean recording;

        RecordedRandom(String fixture) { this.fixture = fixture; }

        void expect(int bound, int value) {
            if (bound > 0) pending.add(new int[] {bound, value});
        }

        @Override public int nextInt(int bound) {
            if (!recording) return super.nextInt(bound);
            int[] draw = pending.poll();
            assertNotNull(fixture + " unexpected draw with bound " + bound, draw);
            assertEquals(fixture + " random bound", draw[0], bound);
            return draw[1];
        }
    }
}
