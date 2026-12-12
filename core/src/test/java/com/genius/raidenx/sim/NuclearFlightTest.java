package com.genius.raidenx.sim;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public final class NuclearFlightTest {
    private static final GameSimulation.Input FIRE = new GameSimulation.Input(false, false, false, false, true, false);

    @Test public void levelOneFlight() throws Exception { replay("nuclear-flight", "l1", false); }
    @Test public void levelTwoFlight() throws Exception { replay("nuclear-flight", "l2", false); }
    @Test public void levelThreeFlight() throws Exception { replay("nuclear-flight", "l3", false); }
    @Test public void levelFourFlight() throws Exception { replay("nuclear-flight", "l4", false); }

    @Test public void launchesAndRecyclesBothNuclearSlots() throws Exception {
        replay("nuclear-flight", "l2", true);
        replay("nuclear-flight", "l3", true);
        for (String fixture : new String[]{"l1", "l4", "l4-primed", "l4-y48", "l4-y340"}) {
            replay("nuclear-dispatch", fixture, true);
        }
    }

    @Test public void retainsOnlyTheLaunchCommittedBeforeFireWasReleased() throws Exception {
        replay("nuclear-dispatch", "l4-gap", true);
        replay("nuclear-dispatch", "l4-pending", true);
    }

    @Test public void levelOneStartsMovingFromTheShipsNextPosition() throws Exception {
        replay("nuclear-dispatch", "l1-moving", true);
    }

    @Test public void flightBoundsIncludeTheExhaustAfterTheSpreadStops() throws Exception {
        for (int level = 1; level <= 4; level++) {
            JsonValue rows = capture("nuclear-flight", "bounds-l" + level).require("flight_bounds_twips");
            int first = 0;
            int previous = -2;
            for (JsonValue row : rows) {
                int tick = row.getInt(0);
                if (tick != previous + 1) first = tick;
                previous = tick;
                int age = tick - first;
                var bounds = WeaponPatterns.nuclearFlightBounds(level, age);
                String label = "Nuclear level " + level + ", flight age " + age;
                assertEquals(label + " left", row.getInt(1), Math.round((bounds.centerX() - bounds.halfWidth()) * 20));
                assertEquals(label + " top", row.getInt(2), Math.round((bounds.centerY() - bounds.halfHeight()) * 20));
                assertEquals(label + " right", row.getInt(3), Math.round((bounds.centerX() + bounds.halfWidth()) * 20));
                assertEquals(label + " bottom", row.getInt(4), Math.round((bounds.centerY() + bounds.halfHeight()) * 20));
            }
        }
    }

    private static void replay(String folder, String name, boolean driveFire) throws Exception {
        JsonValue capture = capture(folder, name);
        int level = capture.getInt("level");
        JsonValue rows = capture.require("trace");
        var game = new GameSimulation(1L);
        var weapons = new WeaponInventory.Snapshot(WeaponInventory.Primary.VULCAN, 0, WeaponInventory.Secondary.NUCLEAR, level);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 15, 1, 0, 0, weapons);
        field(GameSimulation.class, "timelineHeld").setBoolean(game, true);
        while (game.stageTick() < 220) game.tick(GameSimulation.Input.NONE);
        field(GameSimulation.class, "shipX").setDouble(game, rows.child.getDouble(1));
        field(GameSimulation.class, "shipY").setDouble(game, rows.child.getDouble(2));
        Field group = field(GameSimulation.Projectile.class, "group");
        Field speed = field(GameSimulation.Projectile.class, "speed");
        Method launch = GameSimulation.class.getDeclaredMethod("launchShot", GameSimulation.ProjectileType.class,
                WeaponPatterns.Shot.class, int.class, int.class);
        launch.setAccessible(true);
        WeaponPatterns.Shot pattern = WeaponPatterns.nuclear(level)[0];
        if (capture.getBoolean("primed_holders", false)) {
            Arrays.fill((int[]) field(GameSimulation.class, "nuclearHolderLevels").get(game), level);
        }
        JsonValue gap = capture.get("fire_gap");
        int firstPress = Integer.MAX_VALUE;
        if (driveFire) {
            for (JsonValue poll : capture.require("polls")) {
                if (poll.getInt(3) == 1) {
                    firstPress = poll.getInt(0);
                    break;
                }
            }
        }

        boolean[] flying = new boolean[2];
        for (JsonValue row : rows) {
            if (!driveFire) {
                for (int slot = 0; slot < flying.length; slot++) {
                    boolean active = row.getInt(3 + slot * 5) > 1;
                    if (active && !flying[slot]) {
                        launch.invoke(game, GameSimulation.ProjectileType.NUCLEAR, pattern, level, slot);
                    }
                    flying[slot] = active;
                }
            }
            int tick = row.getInt(0);
            boolean inGap = gap != null && !gap.isNull() && tick > gap.getInt(0) && tick <= gap.getInt(1);
            boolean firing = tick >= firstPress && !inGap;
            boolean right = row.getDouble(1) > rows.child.getDouble(1);
            game.tick(right ? new GameSimulation.Input(false, false, false, true, firing, false)
                    : firing ? FIRE : GameSimulation.Input.NONE);
            assertEquals(name + " ship X, source tick " + tick, row.getDouble(1), game.shipX(), 1e-8);
            var slots = new GameSimulation.Projectile[2];
            for (var missile : game.projectiles()) {
                if (missile.type() == GameSimulation.ProjectileType.NUCLEAR) slots[group.getInt(missile)] = missile;
            }
            for (int slot = 0; slot < slots.length; slot++) {
                int column = 3 + slot * 5;
                String label = name + ", slot " + (slot + 1) + ", source tick " + row.getInt(0);
                var missile = slots[slot];
                if (row.getInt(column) == 1) {
                    assertNull(label + " should be idle", missile);
                } else {
                    assertNotNull(label + " should be flying", missile);
                    if (row.getInt(column) == 2) {
                        assertEquals(label + " enters the flight clip", 1, missile.age());
                        continue;
                    }
                    assertEquals(label + " X", row.getDouble(column + 1), missile.x(), 1e-8);
                    assertEquals(label + " Y", row.getDouble(column + 2) + row.getDouble(column + 3), missile.y(), 1e-8);
                    assertEquals(label + " speed", row.getDouble(column + 4), speed.getDouble(missile), 1e-8);
                }
            }
        }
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
}
