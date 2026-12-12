package com.genius.raidenx.sim;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Drives the normal projectile update with the source probe's isolated wrapper attachments. */
public final class RockyProjectilesReplay {
    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        var field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    public static void main(String[] args) throws Exception {
        int lastTick = Integer.parseInt(args[0]);
        int initialShotCount = Integer.parseInt(args[1]);
        double speed = Double.parseDouble(args[2]);
        boolean shipContact = args[3].equals("ship");
        var difficulty = GameSimulation.Difficulty.NORMAL;
        // Each case runs in its own JVM. The SWF fixture includes a stationary lifetime case.
        field(GameSimulation.Difficulty.class, "bulletSpeed").setDouble(difficulty, speed);
        var game = new GameSimulation(42);
        game.startFromCheckpoint(difficulty, 3, 0, 3, 15);
        field(GameSimulation.class, "timelineHeld").setBoolean(game, true);
        field(GameSimulation.class, "scrolling").setBoolean(game, false);
        field(GameSimulation.class, "invulnerableTicks").setInt(game, shipContact ? 0 : Integer.MAX_VALUE);
        field(GameSimulation.class, "shipX").setDouble(game, Double.parseDouble(args[4]));
        field(GameSimulation.class, "shipY").setDouble(game, Double.parseDouble(args[5]));
        var shotCount = field(GameSimulation.class, "wrappedShotCount");
        var shape = field(GameSimulation.Projectile.class, "enemyShotBounds");
        shotCount.setDouble(game, initialShotCount);

        var pending = readCasts(new BufferedReader(new InputStreamReader(System.in)));
        var casts = new LinkedHashMap<Integer, EnemyShotCast>();
        var ids = new IdentityHashMap<EnemyShotCast, Integer>();
        for (int tick = 0; tick <= lastTick; tick++) {
            if (tick != 0) game.tick(GameSimulation.Input.NONE);
            for (Launch launch : pending.getOrDefault(tick, List.of())) {
                var wrapper = game.spawnEnemyShotCast(launch.cast);
                casts.put(launch.id, wrapper);
                ids.put(wrapper, launch.id);
            }
            System.out.println("pool," + tick + "," + (int) shotCount.getDouble(game));
            System.out.println("ship," + tick + "," + game.events().contains(GameSimulation.Event.SHIP_DESTROYED));
            for (var entry : casts.entrySet()) {
                var wrapper = entry.getValue();
                if (game.enemyShotCasts.contains(wrapper)) {
                    System.out.println("wrapper," + tick + "," + entry.getKey() + "," + wrapper.symbol
                            + "," + wrapper.age + "," + (int) wrapper.added);
                }
            }
            for (var projectile : game.projectiles()) {
                if (projectile.enemyShotCast == null) continue;
                var bounds = (WeaponPatterns.Bounds) shape.get(projectile);
                double cx = projectile.x() + bounds.centerX();
                double cy = projectile.y() + bounds.centerY();
                System.out.println("lane," + tick + "," + ids.get(projectile.enemyShotCast) + ","
                        + projectile.castLane + "," + projectile.symbolId() + "," + projectile.x() + ","
                        + projectile.y() + "," + projectile.rotation() + "," + (cx - bounds.halfWidth())
                        + "," + (cy - bounds.halfHeight()) + "," + (cx + bounds.halfWidth())
                        + "," + (cy + bounds.halfHeight()));
            }
        }
    }

    private static Map<Integer, List<Launch>> readCasts(BufferedReader input) throws Exception {
        var casts = new HashMap<Integer, List<Launch>>();
        String line;
        while ((line = input.readLine()) != null) {
            String[] row = line.split(",");
            int tick = Integer.parseInt(row[0]);
            int id = Integer.parseInt(row[1]);
            int symbol = Integer.parseInt(row[2]);
            double x = Double.parseDouble(row[3]);
            double y = Double.parseDouble(row[4]);
            double direction = Double.parseDouble(row[5]);
            casts.computeIfAbsent(tick, ignored -> new ArrayList<>())
                    .add(new Launch(id, new EnemyShotCast.Launch(symbol, x, y, direction)));
        }
        return casts;
    }

    private static final class Launch {
        final int id;
        final EnemyShotCast.Launch cast;

        Launch(int id, EnemyShotCast.Launch cast) {
            this.id = id;
            this.cast = cast;
        }
    }
}
