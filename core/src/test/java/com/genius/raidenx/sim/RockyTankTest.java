package com.genius.raidenx.sim;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

public final class RockyTankTest {
    @Test public void openingShotHitsOnTheOriginalTickAfterContinue() throws Exception {
        replay(250);
    }

    @Test public void openingShotTracksTheShipAtY256() throws Exception {
        replay(256);
    }

    private static JsonValue trace(String name) throws Exception {
        Path path = Path.of("reverse_engineering/reference/stage3-tank/" + name + ".json");
        if (!Files.isRegularFile(path)) path = Path.of("..").resolve(path);
        JsonValue trace = new JsonReader().parse(Files.readString(path));
        assertEquals("333887ce6efd88aed74846120f3621c0f58a37cd91cdf448b8411fb7a9456efc",
                trace.getString("source_sha256"));
        return trace.require("rows");
    }

    @Test public void dodgingFirstShotLeavesOneSecondLaunchThenHoldsFrame167() throws Exception {
        GameSimulation game = new GameSimulation(123L);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 3, 6000, 3, 15);
        var x = GameSimulation.class.getDeclaredField("shipX");
        x.setAccessible(true);
        int shots = 0;
        for (JsonValue row : trace("ship-250-dodge")) {
            int tick = row.getInt(0);
            if (tick == 310) break; // The tractor then adds unrelated shots.
            game.tick(GameSimulation.Input.NONE);
            if (tick == 236) x.setDouble(game, row.getDouble(2));
            if (row.get(8).isNull()) continue;
            GameSimulation.Enemy tank = game.enemies().stream()
                    .filter(e -> e.type() == GameSimulation.EnemyType.TANK4).findFirst().orElseThrow();
            assertEquals("heading at " + tick, row.getDouble(13), tank.rotation(), 1e-8);
            boolean launch = row.get(17).isNull() && !row.get(14).isNull();
            assertEquals("launch at " + tick, launch, game.events().contains(GameSimulation.Event.ENEMY_FIRE));
            if (tick > 300) assertEquals(row.getInt(8), tank.frame());
            if (launch) {
                shots++;
                var shot = game.projectiles().stream().filter(p -> p.age() == 1
                        && p.type() == GameSimulation.ProjectileType.ENEMY).findFirst().orElseThrow();
                assertEquals(row.getDouble(14), shot.x(), 1e-8);
                assertEquals(row.getDouble(15), shot.y(), 1e-8);
            }
        }
        assertEquals(2, shots);
    }

    @Test public void tractorUsesTheOriginalPairedLaunchesAcrossThreeCycles() throws Exception {
        GameSimulation game = new GameSimulation(123L);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 3, 6000, 3, 15);
        var protection = GameSimulation.class.getDeclaredField("invulnerableTicks");
        protection.setAccessible(true);
        protection.setInt(game, 600);
        int pairs = 0, lastId = -1;
        EnemyShotCast[] previous = null;
        for (JsonValue row : trace("tractor-250")) {
            game.tick(GameSimulation.Input.NONE);
            if (row.get(4).isNull()) continue;
            String label = "tick " + row.getInt(0);
            if (previous != null) {
                assertEquals(label, row.getDouble(18), previous[0].added, 0);
                assertEquals(label, row.getDouble(19), previous[1].added, 0);
                previous = null;
            }
            var tractor = game.enemies().stream().filter(e -> e.type() == GameSimulation.EnemyType.TRACTOR)
                    .findFirst().orElseThrow();
            assertEquals(label, row.getDouble(6), tractor.y(), 1e-8);
            var shots = game.projectiles().stream().filter(p -> p.type() == GameSimulation.ProjectileType.ENEMY
                    && p.age() == 1 && (p.x() == 187 || p.x() == 197)).toArray(GameSimulation.Projectile[]::new);
            // Waves 5 and 7 use the same X. The last two original shot wrappers
            // identify a new pair even while the first tractor is reloading.
            int id = row.getInt(11);
            if (id != lastId && !row.get(12).isNull() && !row.get(15).isNull()
                    && row.getDouble(12) == 187 && row.getDouble(15) == 197) {
                assertEquals(label, 2, shots.length);
                for (int i = 0; i < 2; i++) {
                    assertEquals(label, row.getDouble(12 + 3 * i), shots[i].x(), 1e-8);
                    assertEquals(label, row.getDouble(13 + 3 * i), shots[i].y(), 1e-8);
                    assertEquals(label, row.getDouble(14 + 3 * i), shots[i].rotation(), 1e-8);
                }
                pairs++;
                previous = new EnemyShotCast[]{shots[0].enemyShotCast, shots[1].enemyShotCast};
            } else {
                assertEquals(label, 0, shots.length);
            }
            lastId = id;
        }
        assertEquals(19, pairs);
    }

    private static void replay(int shipY) throws Exception {
        GameSimulation game = new GameSimulation(123L);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 3, 6000, 3, 15);
        var height = GameSimulation.class.getDeclaredField("shipY");
        height.setAccessible(true);
        height.setDouble(game, shipY);
        boolean fired = false, hit = false;
        for (JsonValue row : trace("ship-" + shipY)) {
            game.tick(GameSimulation.Input.NONE);
            String label = "tick " + row.getInt(0);
            assertEquals(label, row.getInt(1), game.stageFrame());
            assertEquals(label, row.getInt(6), game.bombs());
            if (hit) {
                assertEquals(label, 0, row.getInt(5));
                assertEquals(label, true, game.events().contains(GameSimulation.Event.SHIP_DEATH_CONTROL_CLOSED));
                return;
            }
            if (row.get(8).isNull()) continue;
            GameSimulation.Enemy tank = game.enemies().stream()
                    .filter(e -> e.type() == GameSimulation.EnemyType.TANK4).findFirst().orElseThrow();
            assertEquals(label, row.getDouble(9), tank.x(), 1e-8);
            assertEquals(label, row.getDouble(10), tank.y(), 1e-8);
            assertEquals(label, row.getDouble(13), tank.rotation(), 1e-8);
            hit = row.getInt(4) == 1;
            assertEquals(label, hit, game.events().contains(GameSimulation.Event.SHIP_DESTROYED));
            boolean launch = !row.get(14).isNull() && !fired;
            assertEquals(label, launch, game.events().contains(GameSimulation.Event.ENEMY_FIRE));
            fired |= launch;
            if (!fired || hit) continue;
            var shot = game.projectiles().stream()
                    .filter(p -> p.type() == GameSimulation.ProjectileType.ENEMY).findFirst().orElse(null);
            assertNotNull(label, shot);
            assertEquals(label, row.getDouble(16), shot.rotation(), 1e-8);
            if (launch) {
                assertEquals(label, row.getDouble(14), shot.x(), 1e-8);
                assertEquals(label, row.getDouble(15), shot.y(), 1e-8);
            }
            // The original publishes the rotated child's bounds in whole twips.
            assertEquals(label, (row.getDouble(18) + row.getDouble(20)) / 2, shot.x(), 0.05);
            assertEquals(label, (row.getDouble(19) + row.getDouble(21)) / 2, shot.y(), 0.05);
        }
        throw new AssertionError("Missing hit and control closure in original trace");
    }
}
