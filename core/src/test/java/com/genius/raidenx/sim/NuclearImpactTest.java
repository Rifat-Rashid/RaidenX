package com.genius.raidenx.sim;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public final class NuclearImpactTest {
    private static final GameSimulation.Input FIRE = new GameSimulation.Input(false, false, false, false, true, false);

    @Test public void levelOneImpactAndReuse() throws Exception { replay(1, ""); }
    @Test public void levelTwoImpactAndReuse() throws Exception { replay(2, ""); }
    @Test public void levelThreeImpactAndReuse() throws Exception { replay(3, ""); }
    @Test public void levelFourImpactAndReuse() throws Exception { replay(4, ""); }

    @Test public void missilesLaunchedAfterTheDetectorUseTheirMovedPose() throws Exception {
        replay(1, "-detector-first");
        replay(4, "-detector-first");
    }

    @Test public void stageOneFlyerCanAcceptAnotherMissileOnTheAwardTick() throws Exception {
        for (int level = 1; level <= 4; level++) {
            replay("flyer-missile-order", "n" + level + "-missile-first");
            replay("flyer-missile-order", "n" + level + "-detector-first");
        }
    }

    @Test public void stageOneTankReadsTheRightMissilePoseAndReusesBothSlots() throws Exception {
        for (int level = 1; level <= 4; level++) {
            replay("tank-missile-order", "n" + level + "-missile-first");
            replay("tank-missile-order", "n" + level + "-detector-first");
        }
        replay("tank-missile-order", "n4-lethal");
    }

    private static void replay(int level, String suffix) throws Exception {
        replay("nuclear-impact", "l" + level + suffix);
    }

    private static void replay(String folder, String fixture) throws Exception {
        Path path = Path.of("reverse_engineering", "reference", folder, fixture + ".json");
        if (!Files.isRegularFile(path)) path = Path.of("..").resolve(path);
        JsonValue capture = new JsonReader().parse(Files.readString(path));
        int level = capture.getInt("level");
        String actor = capture.getString("impact_actor", "satellite");
        boolean flyer = actor.equals("fly");
        boolean tank = actor.equals("tank");
        Map<Integer, JsonValue> placements = byTick(capture.require("detector"));
        Map<Integer, JsonValue> combat = byTick(capture.require("combat"));
        JsonValue rows = capture.require("trace");
        int firstPress = Integer.MAX_VALUE;
        for (JsonValue poll : capture.require("polls")) {
            if (poll.getInt(3) == 1) {
                firstPress = poll.getInt(0);
                break;
            }
        }

        GameSimulation game = new GameSimulation(1);
        var weapons = new WeaponInventory.Snapshot(WeaponInventory.Primary.VULCAN, 0, WeaponInventory.Secondary.NUCLEAR, level);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 15, 1, 0, 0, weapons);
        field(GameSimulation.class, "timelineHeld").setBoolean(game, true);
        while (game.stageTick() < 220) game.tick(GameSimulation.Input.NONE);
        field(GameSimulation.class, "shipY").setDouble(game, rows.child.getDouble(2));
        if (capture.getBoolean("primed_holders", false)) {
            Arrays.fill((int[]) field(GameSimulation.class, "nuclearHolderLevels").get(game), level);
        }
        Method spawn = GameSimulation.class.getDeclaredMethod("spawnEnemy", GameSimulation.EnemyType.class, double.class, double.class);
        spawn.setAccessible(true);
        // The source attaches the target from its tick-zero observer, after motion callbacks.
        game.tick(GameSimulation.Input.NONE);
        var type = flyer ? GameSimulation.EnemyType.FLY
                : tank ? GameSimulation.EnemyType.TANK : GameSimulation.EnemyType.SATELLITE;
        var target = (GameSimulation.Enemy) spawn.invoke(game, type, -100.0, 0.0);
        Field hp = field(GameSimulation.Enemy.class, "hp");
        Field x = field(GameSimulation.Enemy.class, "originX");
        Field y = field(GameSimulation.Enemy.class, "originY");
        Field group = field(GameSimulation.Projectile.class, "group");
        @SuppressWarnings("unchecked")
        var projectiles = (List<GameSimulation.Projectile>) field(GameSimulation.class, "projectiles").get(game);
        if (!flyer) hp.setDouble(target, capture.getInt("impact_hp", 5000));
        double yScale = flyer ? 65229.0 / 65536 : 1;

        for (JsonValue row : rows) {
            int tick = row.getInt(0);
            if (tick == 0) continue;
            JsonValue placement = placements.get(tick);
            if (placement != null) {
                var bounds = flyer ? CombatHitboxes.body(type.symbolId())
                        : CombatHitboxes.enemy(type.symbolId(), target.frame() + 1);
                int next = (target.frame() - (flyer ? 1 : 0)) * 2;
                short[] motion = flyer ? StageOneMotion.FLY : tank ? StageOneMotion.TANK : StageOneMotion.SATELLITE;
                x.setDouble(target, (placement.getDouble(1) + placement.getDouble(3)) / 2
                        - bounds.centerX() - motion[next] / 20.0);
                y.setDouble(target, (placement.getDouble(2) + placement.getDouble(4)) / (2 * yScale)
                        - bounds.centerY() - motion[next + 1] / 20.0);
            }
            game.tick(tick >= firstPress ? FIRE : GameSimulation.Input.NONE);
            // The tank fixture removes newly emitted enemy rounds to isolate the missile contacts.
            if (tank) projectiles.removeIf(shot -> shot.type() == GameSimulation.ProjectileType.ENEMY);
            JsonValue status = combat.get(tick);
            String label = fixture + ", source tick " + tick;
            assertEquals(label + " score", status.getInt(1), game.score());
            if (!flyer && tick >= 12 && !status.get(2).isNull()) {
                assertEquals(label + " target HP", status.getDouble(2), hp.getDouble(target), 1e-8);
            }
            int expectedCues = 0;
            for (int slot = 0; slot < 2; slot++) {
                JsonValue sourceFrame = status.get(3 + slot);
                if (!sourceFrame.isNull() && sourceFrame.asInt() == 2) expectedCues++;
            }
            assertEquals(label + " impact cues", expectedCues,
                    game.events().stream().filter(e -> e == GameSimulation.Event.NUCLEAR_HIT).count());

            var slots = new GameSimulation.Projectile[2];
            for (var missile : game.projectiles()) {
                if (missile.type() == GameSimulation.ProjectileType.NUCLEAR) slots[group.getInt(missile)] = missile;
            }
            for (int slot = 0; slot < slots.length; slot++) {
                int column = 3 + slot * 5;
                int frame = row.getInt(column);
                String slotLabel = label + ", slot " + (slot + 1);
                var missile = slots[slot];
                if (frame == 1) {
                    assertNull(slotLabel + " should be idle", missile);
                } else {
                    assertNotNull(slotLabel + " should be occupied", missile);
                    if (frame == 2) continue;
                    assertEquals(slotLabel + " blast frame", status.getInt(3 + slot) - 1, missile.impactTick());
                    assertEquals(slotLabel + " world Y", row.getDouble(column + 2) + row.getDouble(column + 3),
                            missile.y(), 1e-8);
                }
            }
        }
    }

    private static Map<Integer, JsonValue> byTick(JsonValue rows) {
        Map<Integer, JsonValue> result = new HashMap<>();
        for (JsonValue row : rows) result.put(row.getInt(0), row);
        return result;
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
