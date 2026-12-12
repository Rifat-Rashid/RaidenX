package com.genius.raidenx.sim;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public class HomingRetargetTest {
    @Test public void levelOneReplaysUnfilteredRetargeting() throws Exception { replay(1); }
    @Test public void levelTwoReplaysTheLateRangeAndAngleChecks() throws Exception { replay(2); }
    @Test public void levelThreeReplaysTheRearWindow() throws Exception { replay(3); }
    @Test public void levelFourReplaysTheRearWindow() throws Exception { replay(4); }

    private static void replay(int level) throws Exception {
        Path path = Path.of("reverse_engineering/reference/homing-retarget/l" + level + ".json");
        if (!Files.isRegularFile(path)) path = Path.of("..").resolve(path);
        JsonValue trace = new JsonReader().parse(Files.readString(path)).require("trace");
        Map<Integer, JsonValue> draws = new HashMap<>();
        for (JsonValue row : trace) if (row.getInt(0) == 4) draws.put(row.getInt(2), row);

        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        Method spawn = method("spawnEnemy", GameSimulation.EnemyType.class, double.class, double.class);
        Method launch = method("launchShot", GameSimulation.ProjectileType.class, WeaponPatterns.Shot.class, int.class, int.class);
        Method move = method("moveHomingProjectile", GameSimulation.Projectile.class);

        for (JsonValue row : trace) {
            if (row.getInt(0) != 3) continue;
            int frame = row.getInt(2);
            var random = new RetargetRandom();
            GameSimulation game = constructor.newInstance(random);
            boolean equipped = row.getInt(10) == 1;
            var loadout = new WeaponInventory.Snapshot(WeaponInventory.Primary.VULCAN, 1,
                    equipped ? WeaponInventory.Secondary.HOMING : WeaponInventory.Secondary.NONE, equipped ? level : 0);
            game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 15, 1, 0, 0, loadout);
            var candidate = (GameSimulation.Enemy) spawn.invoke(game, GameSimulation.EnemyType.SATELLITE,
                    row.getDouble(6), row.getDouble(7));
            field(GameSimulation.Enemy.class, "x").setDouble(candidate, row.getDouble(6));
            field(GameSimulation.Enemy.class, "y").setDouble(candidate, row.getDouble(7));
            var gone = (GameSimulation.Enemy) spawn.invoke(game, GameSimulation.EnemyType.SATELLITE, 150.0, 100.0);
            field(GameSimulation.Enemy.class, "removed").setBoolean(gone, true);
            List<?> roster = (List<?>) field(GameSimulation.class, "enemies").get(game);
            roster.subList(row.getInt(9), roster.size()).clear();

            var shot = (GameSimulation.Projectile) launch.invoke(game, GameSimulation.ProjectileType.HOMING,
                    WeaponPatterns.homing(level)[0], level, 0);
            field(GameSimulation.Projectile.class, "x").setDouble(shot, row.getDouble(3));
            field(GameSimulation.Projectile.class, "y").setDouble(shot, row.getDouble(4));
            field(GameSimulation.Projectile.class, "rotation").setDouble(shot, row.getDouble(5));
            field(GameSimulation.Projectile.class, "age").setInt(shot, frame - 2);
            Field target = field(GameSimulation.Projectile.class, "target");
            int prior = row.getInt(8);
            target.set(shot, prior == 1 ? candidate : prior == 2 ? gone : null);

            random.recording = true;
            move.invoke(game, shot);
            String label = "Homing level " + level + ", source frame " + frame;
            JsonValue drawn = draws.get(frame);
            assertEquals(label + " random calls", drawn != null && drawn.getInt(3) > 0 ? 1 : 0, random.calls);
            assertSame(label + " target", row.get(11).isNull() ? null : row.getInt(11) == 0 ? candidate : gone, target.get(shot));
            assertEquals(label + " heading", 0, Math.IEEEremainder(shot.rotation() - row.getDouble(14), 360), 1e-4);
            assertEquals(label + " moved x", row.getDouble(12), shot.x(), 1e-9);
            assertEquals(label + " moved y", row.getDouble(13), shot.y(), 1e-9);
        }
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

    private static final class RetargetRandom extends Random {
        boolean recording;
        int calls;

        @Override public int nextInt(int bound) {
            if (!recording) return super.nextInt(bound);
            assertEquals("single target in the controlled roster", 1, bound);
            calls++;
            return 0;
        }
    }
}
