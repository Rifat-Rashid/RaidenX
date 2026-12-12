package com.genius.raidenx.sim;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class HomingDetectorOrderTest {
    @Test public void levelOneReadsThePublishedPoseInBothOrders() throws Exception {
        replay(1, "missile-first");
        replay(1, "detector-first");
    }

    @Test public void levelFourReadsThePublishedPoseInBothOrders() throws Exception {
        replay(4, "missile-first");
        replay(4, "detector-first");
        replay(4, "angled");
    }

    @Test public void middleLevelsReadThePublishedPoseInBothOrders() throws Exception {
        for (int level : new int[]{2, 3}) {
            replay(level, "missile-first");
            replay(level, "detector-first");
        }
    }

    @Test public void stageOneFlyerReadsTheRightMissilePoseAndAwardsOnTheNextTick() throws Exception {
        for (int level = 1; level <= 4; level++) {
            replay("flyer-missile-order", "h" + level + "-missile-first", level);
            replay("flyer-missile-order", "h" + level + "-detector-first", level);
        }
    }

    @Test public void stageOneTankReadsTheRightMissilePose() throws Exception {
        for (int level = 1; level <= 4; level++) {
            replay("tank-missile-order", "h" + level + "-missile-first", level);
            replay("tank-missile-order", "h" + level + "-detector-first", level);
        }
        replay("tank-missile-order", "h4-lethal", 4);
    }

    @Test public void laserHitsFlyersAndTanksInBothOrders() throws Exception {
        replayPrimary("laser");
    }

    @Test public void vulcanHitsFlyersAndTanksInBothOrders() throws Exception {
        replayPrimary("vulcan");
    }

    @Test public void vulcanSpreadFollowsTheLocalTransformUntilTheSpark() throws Exception {
        for (int lane = 1; lane <= 4; lane++) {
            replay("vulcan-detector-order", "tank-8-detector-first-lane" + lane, 8);
            replay("vulcan-detector-order", "tank-8-vulcan-first-lane" + lane, 8);
        }
    }

    private static void replayPrimary(String weapon) throws Exception {
        for (String actor : new String[]{"fly", "tank"}) {
            for (int level : new int[]{1, 8}) {
                replay(weapon + "-detector-order", actor + "-" + level + "-" + weapon + "-first", level);
                replay(weapon + "-detector-order", actor + "-" + level + "-detector-first", level);
            }
        }
    }

    private static void replay(int level, String fixture) throws Exception {
        replay("homing-detector-order", "l" + level + "-" + fixture, level);
    }

    private static void replay(String folder, String label, int level) throws Exception {
        Path path = Path.of("reverse_engineering", "reference", folder, label + ".json");
        if (!Files.isRegularFile(path)) path = Path.of("..").resolve(path);
        JsonValue capture = new JsonReader().parse(Files.readString(path));
        String order = capture.getString("contact");
        boolean vulcan = folder.equals("vulcan-detector-order");
        boolean homing = !vulcan && !folder.equals("laser-detector-order");
        String actor = capture.getString("contact_actor", "satellite");
        boolean flyer = actor.equals("fly");
        boolean tank = actor.equals("tank");
        JsonValue rows = capture.require("trace");
        JsonValue anchor = null;
        int launch = 0;
        int detector = 0;
        Map<Integer, JsonValue> samples = new HashMap<>();
        Map<Integer, JsonValue> bounds = new HashMap<>();
        Map<Integer, JsonValue> impacts = new HashMap<>();
        for (JsonValue row : rows) {
            int tick = row.getInt(1);
            switch (row.getInt(0)) {
                case 2: if (row.getInt(2) == 1 && launch == 0) launch = tick; break;
                case 6: anchor = row; break;
                case 7: samples.put(tick, row); break;
                case 8: bounds.put(tick, row); break;
                case 10: detector = tick; break;
                case 11: impacts.put(tick, row); break;
                default: break;
            }
        }
        assertNotNull(label + " marked flight", anchor);
        boolean detectorFirst = order.equals("detector-first");
        assertTrue(label + " observed registration order", detectorFirst ? detector < launch : launch < detector);
        assertEquals(label + " captured blast", 1, impacts.size());
        int start = anchor.getInt(1);
        GameSimulation game = new GameSimulation(1);
        var primary = vulcan ? WeaponInventory.Primary.VULCAN : WeaponInventory.Primary.LASER;
        var stock = homing
                ? new WeaponInventory.Snapshot(WeaponInventory.Primary.VULCAN, 0, WeaponInventory.Secondary.HOMING, level)
                : new WeaponInventory.Snapshot(primary, level, WeaponInventory.Secondary.NONE, 0);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 15, 1, 0, 0, stock);
        field(GameSimulation.class, "timelineHeld").setBoolean(game, true);
        while (game.stageTick() < 220) game.tick(GameSimulation.Input.NONE);
        Method spawn = method("spawnEnemy", GameSimulation.EnemyType.class, double.class, double.class);
        var type = flyer ? GameSimulation.EnemyType.FLY
                : tank ? GameSimulation.EnemyType.TANK : GameSimulation.EnemyType.SATELLITE;
        var target = (GameSimulation.Enemy) spawn.invoke(game, type, -100.0, 0.0);
        for (int i = 0; i < 15; i++) game.tick(GameSimulation.Input.NONE);
        field(GameSimulation.Enemy.class, flyer || tank ? "damageCallbackTick" : "satelliteDetectorTick")
                .setInt(target, game.stageTick() - start + detector);
        Field hp = field(GameSimulation.Enemy.class, "hp");
        Field originX = field(GameSimulation.Enemy.class, "originX");
        Field originY = field(GameSimulation.Enemy.class, "originY");
        if (!flyer) hp.setDouble(target, capture.getDouble("contact_hp", 500));
        int lane = capture.getInt("lane", 0);
        var weapon = homing ? GameSimulation.ProjectileType.HOMING : GameSimulation.ProjectileType.valueOf(primary.name());
        var pattern = homing ? WeaponPatterns.homing(level)[0]
                : vulcan ? WeaponPatterns.vulcan(level)[lane] : WeaponPatterns.laser(level)[0];
        var hitEvent = homing ? GameSimulation.Event.HOMING_HIT
                : vulcan ? GameSimulation.Event.VULCAN_BLAST : GameSimulation.Event.LASER_HIT;
        if (lane != 0) {
            field(GameSimulation.class, "shipX").setDouble(game, anchor.getDouble(3));
            field(GameSimulation.class, "shipY").setDouble(game, anchor.getDouble(4) - pattern.offsetY());
        }
        var shot = (GameSimulation.Projectile) method("launchShot", GameSimulation.ProjectileType.class,
                WeaponPatterns.Shot.class, int.class, int.class).invoke(game, weapon, pattern, level, 0);
        field(GameSimulation.Projectile.class, "movementRegistrationTick").setInt(shot, game.stageTick() - start + launch);
        field(GameSimulation.Projectile.class, "age").setInt(shot, anchor.getInt(2) - 2);
        field(GameSimulation.Projectile.class, "x").setDouble(shot, anchor.getDouble(3));
        field(GameSimulation.Projectile.class, "y").setDouble(shot, anchor.getDouble(4));
        if (homing) {
            field(GameSimulation.Projectile.class, "rotation").setDouble(shot, anchor.getDouble(5));
            field(GameSimulation.Projectile.class, "vx").setDouble(shot, 0);
            field(GameSimulation.Projectile.class, "vy").setDouble(shot, 0);
        }
        if (vulcan) field(GameSimulation.Projectile.class, "vulcanLane").setInt(shot, lane);
        Field lock = field(GameSimulation.Projectile.class, "target");

        int checkedImpacts = 0;
        double yScale = flyer ? 65229.0 / 65536 : 1;
        for (int tick = start + 1; samples.containsKey(tick); tick++) {
            JsonValue placement = bounds.get(tick - 1);
            if (placement != null) {
                var collider = flyer ? CombatHitboxes.body(type.symbolId())
                        : CombatHitboxes.enemy(type.symbolId(), target.frame() + 1);
                int next = (target.frame() - (flyer ? 1 : 0)) * 2;
                short[] motion = flyer ? StageOneMotion.FLY : tank ? StageOneMotion.TANK : StageOneMotion.SATELLITE;
                originX.setDouble(target, (placement.getDouble(2) + placement.getDouble(4)) / 2
                        - collider.centerX() - motion[next] / 20.0);
                originY.setDouble(target, (placement.getDouble(3) + placement.getDouble(5)) / (2 * yScale)
                        - collider.centerY() - motion[next + 1] / 20.0);
            }
            // The source probe clears the linked targets before arming this controlled flight.
            lock.set(shot, null);
            game.tick(GameSimulation.Input.NONE);
            JsonValue state = samples.get(tick);
            String atTick = label + ", source tick " + tick;
            if (!flyer) assertEquals(atTick + " target HP", state.getDouble(6), hp.getDouble(target), 1e-8);
            assertEquals(atTick + " score", state.getInt(7), game.score());
            assertEquals(atTick + " active slot", state.getInt(2) > 1, game.projectiles().contains(shot));
            if (state.getInt(2) > 1) {
                assertEquals(atTick + " X", state.getDouble(3), shot.x(), 1e-8);
                assertEquals(atTick + " Y", state.getDouble(4), shot.y(), 1e-8);
                if (lane != 0) assertEquals(atTick + " rotation", state.getDouble(5), shot.rotation(), 1e-8);
            }
            JsonValue impact = impacts.get(tick - 1);
            var cues = game.eventPositions().stream().filter(event -> event.event() == hitEvent)
                    .toArray(GameSimulation.EventPosition[]::new);
            assertEquals(atTick + " number of blast cues", impact == null ? 0 : 1, cues.length);
            if (impact != null) {
                checkedImpacts++;
                assertEquals(atTick + " blast X", impact.getDouble(lane == 0 ? 2 : 4), cues[0].x(), 1e-8);
                assertEquals(atTick + " blast Y", impact.getDouble(3), cues[0].y(), 1e-8);
                if (lane != 0) assertEquals(atTick + " spark rotation", impact.getDouble(5), cues[0].rotation(), 1e-8);
                if (homing) {
                    assertEquals(atTick + " last flight X", state.getDouble(3), shot.x(), 1e-8);
                    assertEquals(atTick + " last flight Y", state.getDouble(4), shot.y(), 1e-8);
                }
                break;
            }
        }
        assertEquals(label + " reproduced blast", 1, checkedImpacts);
    }

    private static Method method(String name, Class<?>... parameters) throws Exception {
        Method method = GameSimulation.class.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
