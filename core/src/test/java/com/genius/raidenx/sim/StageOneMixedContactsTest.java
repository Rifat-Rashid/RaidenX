package com.genius.raidenx.sim;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class StageOneMixedContactsTest {
    @Test
    public void oneVulcanShotCanHitBothSatellitesWithOrWithoutTheRedBomb() throws Exception {
        for (String fixture : List.of("slot-1", "slot-2", "vulcan-only")) replay("stage1-mixed-contacts", fixture, false);
    }

    @Test
    public void bothSatellitesReadVulcanAndNuclearBeforeTheBombAndThenReadTheBlast() throws Exception {
        replay("stage1-mixed-contacts", "nuclear-red", false);
        replay("stage1-mixed-contacts", "nuclear-vulcan", false);
    }

    @Test
    public void bothSatellitesReadTheSameHomingFlightBeforeTheMissileResets() throws Exception {
        replay("stage1-homing-overlap", "slot-1", true);
        replay("stage1-homing-overlap", "homing-only", true);
        replay("stage1-homing-overlap", "vulcan-homing-red", true);
    }

    @Test
    public void bothSatellitesReadLaserBeforeTheMissileAndBlueBomb() throws Exception {
        for (String fixture : List.of("laser-only", "laser-blue-full", "laser-nuclear-blue")) {
            replay("stage1-mixed-contacts", fixture, false);
        }
    }

    @Test
    public void straightShotsHitTheSharedEdgeAndMissTheOneTwipGap() throws Exception {
        for (String fixture : List.of("vulcan-edge-x", "vulcan-edge-y", "laser-edge-x")) {
            replay("stage1-mixed-contacts", fixture, false);
        }
    }

    @Test
    public void laserReadsBothDetectorOrdersAndAdvancesBeforeTheBlast() throws Exception {
        replay("stage1-mixed-contacts", "laser-first", false);
        replay("stage1-mixed-contacts", "laser-edge-y", false);
    }

    @Test
    public void rotatedHomingFlightHitsTheSharedEdgeAndMissesTheOneTwipGap() throws Exception {
        for (String fixture : List.of("edge-x", "edge-y", "edge-x-level1", "edge-y-112", "edge-y-level2",
                "edge-x-level3", "edge-y-level4")) replay("stage1-homing-overlap", fixture, true);
    }

    private static void replay(String directory, String fixture, boolean homing) throws Exception {
        Path path = Path.of("reverse_engineering/reference", directory, fixture + ".json");
        if (!Files.isRegularFile(path)) path = Path.of("..").resolve(path);
        JsonValue capture = new JsonReader().parse(Files.readString(path));
        JsonValue trace = capture.require("trace");
        boolean nuclear = capture.getBoolean("nuclear", false);
        boolean laser = capture.getBoolean("laser", false);
        boolean laserFirst = capture.getBoolean("laser_first", false);
        boolean blue = capture.getBoolean("blue_bomb", false);
        boolean vulcanWithHoming = homing && capture.getBoolean("vulcan", false);
        int homingLevel = capture.getInt("edge_level", 1);
        JsonValue anchor = rows(trace, 1, -1).get(0);
        int tick = anchor.getInt(1);
        List<JsonValue> hits = rows(trace, 2, tick);
        boolean edgeFixture = capture.has("edge_axis");
        List<JsonValue> placements = edgeFixture ? rows(trace, 6, tick) : hits;
        List<JsonValue> sweeps = edgeFixture && homing ? rows(trace, 7, tick) : List.of();
        JsonValue afterContact = rows(trace, 0, tick).get(0);
        JsonValue afterAward = rows(trace, 0, tick + 1).get(0);
        assertEquals(fixture, edgeFixture ? 1 : 2, hits.size());
        assertEquals(fixture + " detectors", 2, placements.size());
        if (!sweeps.isEmpty()) {
            assertEquals(fixture + " detector sweeps", 2, sweeps.size());
            for (JsonValue sweep : sweeps) {
                boolean touching = sweep.getInt(2) == 1;
                assertEquals(fixture + " positions one twip apart", 1, Math.abs(sweep.getInt(3) - sweep.getInt(4)));
                assertEquals(fixture + " source position", sweep.getInt(touching ? 3 : 4), sweep.getInt(5));
                assertEquals(fixture + " direct hit", touching ? 1 : 0, sweep.getInt(6));
            }
        } else if (edgeFixture) {
            boolean horizontal = capture.getString("edge_axis").equals("x");
            JsonValue touching = placements.get(0);
            JsonValue separate = placements.get(1);
            assertEquals(fixture + " shared edge", touching.getDouble(horizontal ? 9 : 10),
                    touching.getDouble(horizontal ? 3 : 4), 1e-9);
            double gap = horizontal ? separate.getDouble(7) - separate.getDouble(5)
                    : separate.getDouble(4) - separate.getDouble(10);
            assertEquals(fixture + " one source twip gap", 0.05, gap, 1e-9);
        }

        GameSimulation game = new GameSimulation(1);
        if (nuclear || homing || laser) {
            var secondary = nuclear ? WeaponInventory.Secondary.NUCLEAR
                    : homing ? WeaponInventory.Secondary.HOMING : WeaponInventory.Secondary.NONE;
            var primary = laser ? WeaponInventory.Primary.LASER : WeaponInventory.Primary.VULCAN;
            var weapons = new WeaponInventory.Snapshot(primary, 1, secondary, homing ? homingLevel : nuclear ? 1 : 0, 0);
            game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 15, 1, 0, 0, weapons);
        } else {
            game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 15);
        }
        field(GameSimulation.class, "timelineHeld").setBoolean(game, true);
        while (game.stageTick() < 220) game.tick(GameSimulation.Input.NONE);
        Method spawn = method(GameSimulation.class, "spawnEnemy", GameSimulation.EnemyType.class, double.class, double.class);
        List<GameSimulation.Enemy> satellites = new ArrayList<>();
        for (int i = 0; i < placements.size(); i++) {
            satellites.add((GameSimulation.Enemy) spawn.invoke(game, GameSimulation.EnemyType.SATELLITE, 150.0, 0.0));
        }
        for (int i = 0; i < 21; i++) game.tick(GameSimulation.Input.NONE);
        Field hp = field(GameSimulation.Enemy.class, "hp");
        Field originX = field(GameSimulation.Enemy.class, "originX");
        Field originY = field(GameSimulation.Enemy.class, "originY");
        Method weaponBounds = method(GameSimulation.Enemy.class, "weaponBounds");
        List<JsonValue> vulcanHits = vulcanWithHoming ? rows(trace, 5, tick) : hits;
        field(GameSimulation.class, "score").setInt(game, vulcanHits.get(0).getInt(4));
        for (int i = 0; i < placements.size(); i++) {
            JsonValue hit = placements.get(i);
            GameSimulation.Enemy enemy = satellites.get(hit.getInt(2) - 1);
            var bounds = (WeaponPatterns.Bounds) weaponBounds.invoke(enemy);
            if (edgeFixture) {
                // The SWF probe places the detector after movement in the contact callback.
                int next = enemy.frame() * 2;
                originX.setDouble(enemy, center(hit, 3, 5) - bounds.centerX() - StageOneMotion.SATELLITE[next] / 20.0);
                originY.setDouble(enemy, center(hit, 4, 6) - bounds.centerY() - StageOneMotion.SATELLITE[next + 1] / 20.0);
            } else {
                originX.setDouble(enemy, originX.getDouble(enemy) + center(hit, 15, 17) - enemy.x() - bounds.centerX());
                originY.setDouble(enemy, originY.getDouble(enemy) + center(hit, 16, 18) - enemy.y() - bounds.centerY());
            }
            hp.setDouble(enemy, edgeFixture ? anchor.getDouble(8 + hit.getInt(2) - 1) : vulcanHits.get(i).getDouble(3));
        }

        field(GameSimulation.class, "shipY").setDouble(game, 250);
        if (blue || capture.getBoolean("red_bomb")) {
            var bomb = blue ? GameSimulation.BombType.BLUE : GameSimulation.BombType.RED;
            method(GameSimulation.class, "startBomb", GameSimulation.BombType.class).invoke(game, bomb);
            field(GameSimulation.Bomb.class, "frame").setInt(game.activeBombs().get(0), afterContact.getInt(2) - 1);
        }
        // The source probe moves the ship away after launch so the aligned detectors cannot ram it.
        if (homing || edgeFixture) field(GameSimulation.class, "shipX").setDouble(game, 275);
        var type = homing ? GameSimulation.ProjectileType.HOMING
                : laser ? GameSimulation.ProjectileType.LASER : GameSimulation.ProjectileType.VULCAN;
        WeaponPatterns.Shot pattern = (homing ? WeaponPatterns.homing(homingLevel)
                : laser ? WeaponPatterns.laser(1) : WeaponPatterns.vulcan(1))[0];
        Method launch = method(GameSimulation.class, "launchShot", GameSimulation.ProjectileType.class,
                WeaponPatterns.Shot.class, int.class, int.class);
        var shot = (GameSimulation.Projectile) launch.invoke(game, type, pattern, homing ? homingLevel : 1, 0);
        JsonValue firstHit = hits.get(0);
        if (homing) {
            field(GameSimulation.Projectile.class, "age").setInt(shot, firstHit.getInt(10) - 3);
            if (edgeFixture) {
                // Isolate the occupied bounds of the captured pose from the incoming velocity.
                double heading = Math.toRadians(firstHit.getDouble(23));
                double thrust = WeaponPatterns.homingFlight(homingLevel).thrust();
                field(GameSimulation.Projectile.class, "vx").setDouble(shot, -thrust * Math.sin(heading));
                field(GameSimulation.Projectile.class, "vy").setDouble(shot, thrust * Math.cos(heading));
            }
            field(GameSimulation.Projectile.class, "x").setDouble(shot, firstHit.getDouble(8) + (edgeFixture ? 1e-7 : 0));
            field(GameSimulation.Projectile.class, "y").setDouble(shot, firstHit.getDouble(9) + (edgeFixture ? 1e-7 : 0));
            field(GameSimulation.Projectile.class, "rotation").setDouble(shot, firstHit.getDouble(23));
        } else {
            setStraightFlightAnchor(game, shot, pattern, center(firstHit, 19, 21), center(firstHit, 20, 22));
            if (laserFirst) {
                JsonValue previous = rows(trace, 8, tick - 1).get(0);
                field(GameSimulation.Projectile.class, "y").setDouble(shot, previous.getDouble(2) + previous.getDouble(3));
                int elapsed = tick - rows(trace, 7, -1).get(0).getInt(1);
                field(GameSimulation.Projectile.class, "movementRegistrationTick").setInt(shot, game.stageTick() - elapsed);
            }
        }
        if (vulcanWithHoming) {
            var primary = WeaponPatterns.vulcan(1)[0];
            var vulcan = (GameSimulation.Projectile) launch.invoke(game, GameSimulation.ProjectileType.VULCAN, primary, 1, 0);
            setStraightFlightAnchor(game, vulcan, primary, center(firstHit, 15, 17), center(firstHit, 16, 18));
        }

        GameSimulation.Projectile missile = null;
        if (nuclear) {
            JsonValue contact = rows(trace, 5, tick).get(0);
            var nuclearPattern = WeaponPatterns.nuclear(1)[0];
            var bounds = WeaponPatterns.nuclearFlightBounds(1, 1);
            missile = (GameSimulation.Projectile) launch.invoke(game, GameSimulation.ProjectileType.NUCLEAR, nuclearPattern, 1, 0);
            field(GameSimulation.Projectile.class, "age").setInt(missile, 1);
            field(GameSimulation.Projectile.class, "x").setDouble(missile, center(contact, 11, 13) - bounds.centerX());
            field(GameSimulation.Projectile.class, "y").setDouble(missile,
                    center(contact, 12, 14) - bounds.centerY() + nuclearPattern.speed() * WeaponPatterns.NUCLEAR_ACCELERATION);
        }

        game.tick(GameSimulation.Input.NONE);
        if (edgeFixture) {
            if (homing) {
                assertEquals(fixture + " missile x", firstHit.getDouble(8), shot.x(), 1e-9);
                assertEquals(fixture + " missile y", firstHit.getDouble(9), shot.y(), 1e-9);
                assertEquals(fixture + " missile heading", firstHit.getDouble(23), shot.rotation(), 1e-9);
            } else {
                var bounds = pattern.bounds();
                JsonValue source = placements.get(0);
                assertEquals(fixture + " shot left", source.getDouble(7), shot.x() + bounds.centerX() - bounds.halfWidth(), 1e-9);
                double detectorY = laserFirst ? shot.y() + pattern.speed() : shot.y();
                assertEquals(fixture + " shot top", source.getDouble(8), detectorY + bounds.centerY() - bounds.halfHeight(), 1e-9);
                assertEquals(fixture + " shot right", source.getDouble(9), shot.x() + bounds.centerX() + bounds.halfWidth(), 1e-9);
                assertEquals(fixture + " shot bottom", source.getDouble(10), detectorY + bounds.centerY() + bounds.halfHeight(), 1e-9);
            }
            for (int i = 0; i < satellites.size(); i++) {
                var enemy = satellites.get(i);
                var target = (WeaponPatterns.Bounds) weaponBounds.invoke(enemy);
                assertEquals(fixture + " detector left", placements.get(i).getDouble(3),
                        enemy.x() + target.centerX() - target.halfWidth(), 1e-9);
                assertEquals(fixture + " detector top", placements.get(i).getDouble(4),
                        enemy.y() + target.centerY() - target.halfHeight(), 1e-9);
            }
        }
        assertEquals(fixture + " damage score", afterContact.getInt(4), game.score());
        assertEquals(fixture + " impact cue on contact tick", laser || homing && !vulcanWithHoming ? 0 : 1,
                game.events().stream().filter(e -> e == GameSimulation.Event.VULCAN_HIT || e == GameSimulation.Event.HOMING_HIT
                        || e == GameSimulation.Event.LASER_HIT).count());
        assertTrue(fixture + " flight remains visible for the contact tick", game.projectiles().contains(shot));
        for (int i = 0; i < satellites.size(); i++) {
            assertEquals(fixture + " satellite " + (i + 1), afterContact.getDouble(5 + i), hp.getDouble(satellites.get(i)), 0);
        }
        assertTrue(fixture + " lethal satellite still present on impact tick", game.enemies().containsAll(satellites));
        if (missile != null) assertEquals(fixture + " flight remains visible during contact", 0, missile.impactTick());

        game.tick(GameSimulation.Input.NONE);
        assertEquals(fixture + " following score and single defeat award", afterAward.getInt(4), game.score());
        assertEquals(fixture + " one defeat", 1, game.events().stream().filter(e -> e == GameSimulation.Event.ENEMY_DESTROYED).count());
        int defeated = capture.getInt("low_slot") - 1;
        int surviving = 1 - defeated;
        assertFalse(fixture + " lethal satellite removed on next tick", game.enemies().contains(satellites.get(defeated)));
        assertEquals(fixture + " surviving satellite HP on next tick", afterAward.getDouble(5 + surviving),
                hp.getDouble(satellites.get(surviving)), 0);
        assertFalse(fixture + " spent flight reset", game.projectiles().contains(shot));
        if (homing) {
            assertEquals(fixture + " one Homing impact on reset", 1,
                    game.events().stream().filter(e -> e == GameSimulation.Event.HOMING_HIT).count());
        }
        if (laser) {
            assertEquals(fixture + " one Laser impact on reset", 1,
                    game.events().stream().filter(e -> e == GameSimulation.Event.LASER_HIT).count());
            if (capture.require("fields").has("8")) {
                JsonValue blast = rows(trace, 8, tick + 1).get(0);
                var impact = game.eventPositions().stream()
                        .filter(event -> event.event() == GameSimulation.Event.LASER_HIT).findFirst().orElseThrow();
                assertEquals(fixture, blast.getDouble(4), impact.x(), 1e-9);
                assertEquals(fixture, blast.getDouble(5), impact.y(), 1e-9);
            }
        }
        if (fixture.equals("laser-blue-full")) {
            // The original detector keeps the earlier damage through Blue frames 31 and 71.
            for (int sourceTick = tick + 2; sourceTick <= tick + 53; sourceTick++) {
                JsonValue sample = rows(trace, 0, sourceTick).get(0);
                game.tick(GameSimulation.Input.NONE);
                assertEquals("Blue bomb frame", sample.getInt(2), game.activeBombs().get(0).frame());
                assertEquals("Blue score at frame " + sample.getInt(2), sample.getInt(4), game.score());
                assertEquals("Blue HP at frame " + sample.getInt(2), sample.getDouble(5 + surviving),
                        hp.getDouble(satellites.get(surviving)), 0);
            }
        }
        if (missile != null) {
            assertEquals(fixture + " first visible blast", 1, missile.impactTick());
            assertEquals(fixture + " one missile impact", 1, game.events().stream().filter(e -> e == GameSimulation.Event.NUCLEAR_HIT).count());
            if (capture.getBoolean("red_bomb")) {
                // The surviving satellite stays within every populated blast pose, through reset.
                for (int offset = 2; offset <= 8; offset++) {
                    JsonValue sample = rows(trace, 0, tick + offset).get(0);
                    game.tick(GameSimulation.Input.NONE);
                    assertEquals(fixture + " score after Nuclear tick " + offset, sample.getInt(4), game.score());
                    assertEquals(fixture + " HP after Nuclear tick " + offset, sample.getDouble(5 + surviving),
                            hp.getDouble(satellites.get(surviving)), 0);
                    boolean stillBlasting = sample.getInt(8) == 3;
                    assertEquals(fixture + " blast lifespan " + offset, stillBlasting, game.projectiles().contains(missile));
                    if (stillBlasting) assertEquals(fixture + " blast pose", sample.getInt(9) - 1, missile.impactTick());
                    assertFalse(fixture + " impact cue plays once", game.events().contains(GameSimulation.Event.NUCLEAR_HIT));
                }
            }
        }
    }

    private static void setStraightFlightAnchor(GameSimulation game, GameSimulation.Projectile shot, WeaponPatterns.Shot pattern,
                                                double x, double y) throws Exception {
        field(GameSimulation.Projectile.class, "age").setInt(shot, 1);
        field(GameSimulation.Projectile.class, "movementRegistrationTick").setInt(shot, game.stageTick());
        field(GameSimulation.Projectile.class, "x").setDouble(shot, x - pattern.bounds().centerX());
        field(GameSimulation.Projectile.class, "y").setDouble(shot, y - pattern.bounds().centerY() + pattern.speed());
    }

    private static List<JsonValue> rows(JsonValue trace, int kind, int tick) {
        List<JsonValue> rows = new ArrayList<>();
        for (JsonValue row : trace) if (row.getInt(0) == kind && (tick < 0 || row.getInt(1) == tick)) rows.add(row);
        return rows;
    }

    private static double center(JsonValue row, int min, int max) {
        return (row.getDouble(min) + row.getDouble(max)) / 2;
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
}
