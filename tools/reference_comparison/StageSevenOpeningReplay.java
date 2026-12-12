package com.genius.raidenx.sim;

import com.genius.raidenx.sim.GameSimulation.Enemy;
import com.genius.raidenx.sim.WeaponPatterns.Bounds;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/** Replays the source's first asteroid wave through the production Stage 7 checkpoint. */
public final class StageSevenOpeningReplay {
    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        var result = type.getDeclaredField(name);
        result.setAccessible(true);
        return result;
    }

    private static Method method(Class<?> type, String name) throws ReflectiveOperationException {
        var result = type.getDeclaredMethod(name);
        result.setAccessible(true);
        return result;
    }

    private static void write(String record, int tick, Object... values) {
        var line = new StringBuilder(record).append(',').append(tick);
        for (Object value : values) line.append(',').append(value);
        System.out.println(line);
    }

    public static void main(String[] args) throws Exception {
        int lastTick = Integer.parseInt(args[0]);
        var pilot = new BufferedReader(new InputStreamReader(System.in));
        var random = new OpeningRandom(pilot);
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        var game = constructor.newInstance(random);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 7, Integer.parseInt(args[1]),
                Integer.parseInt(args[2]), Integer.parseInt(args[3]));
        random.enabled = true;

        var deathTicks = field(GameSimulation.class, "deathTicks");
        var respawnTicks = field(GameSimulation.class, "respawnTicks");
        var waveClock = field(GameSimulation.class, "timelineClock");
        var waveDelay = field(GameSimulation.class, "timelineDelay");
        var width = field(Enemy.class, "meteorWidth");
        var velocityX = field(Enemy.class, "horizontalSpeed");
        var velocityY = field(Enemy.class, "diveSpeed");
        var hp = field(Enemy.class, "hp");
        var spawnTick = field(Enemy.class, "asteroidSpawnTick");
        var weaponBounds = method(Enemy.class, "weaponBounds");
        var damageX = method(Enemy.class, "damageX");
        var damageY = method(Enemy.class, "damageY");
        Map<Enemy, Integer> asteroidOrder = new HashMap<>();
        Map<Enemy, Double> hpBeforeBlast = new HashMap<>();
        random.beforeBlast = () -> {
            for (Enemy asteroid : game.enemies()) {
                if (asteroid.type() != GameSimulation.EnemyType.ASTEROID || asteroidOrder.containsKey(asteroid)) continue;
                try {
                    hpBeforeBlast.put(asteroid, hp.getDouble(asteroid));
                } catch (IllegalAccessException error) {
                    throw new IllegalStateException("Unable to observe initialized asteroid HP", error);
                }
            }
        };

        // Reference tick 0 is the first root sample after Stage 7 has initialized.
        for (int tick = 0; tick <= lastTick; tick++) {
            boolean inputEnabled = game.controlsEnabled() && deathTicks.getInt(game) == 0 && respawnTicks.getInt(game) == 0;
            random.beginTick();
            game.tick(GameSimulation.Input.NONE);
            boolean hit = game.events().contains(GameSimulation.Event.SHIP_DESTROYED);
            write("state", tick, game.stageFrame(), game.scrolling(), game.scrollY() + StageSevenTimeline.BACKDROP_START_Y,
                    waveClock.getDouble(game), waveDelay.getDouble(game), game.shipX(), game.shipY(), inputEnabled,
                    game.bombs(), game.credits(), game.score(), deathTicks.getInt(game) > 0);
            for (int delay : random.emitterDraws) write("emitter", tick, delay);
            if (hit) write("death", tick);
            for (Enemy asteroid : game.enemies()) {
                if (asteroid.type() != GameSimulation.EnemyType.ASTEROID) continue;
                double x = (double) damageX.invoke(asteroid);
                double y = (double) damageY.invoke(asteroid);
                Integer order = asteroidOrder.get(asteroid);
                if (order == null) {
                    order = asteroidOrder.size() + 1;
                    asteroidOrder.put(asteroid, order);
                    write("meteor", tick, order, spawnTick.getInt(asteroid) - 1, x, y, width.getDouble(asteroid),
                            velocityX.getDouble(asteroid), velocityY.getDouble(asteroid),
                            hpBeforeBlast.getOrDefault(asteroid, hp.getDouble(asteroid)));
                    hpBeforeBlast.remove(asteroid);
                }
                if (!hit) continue;
                Bounds bounds = (Bounds) weaponBounds.invoke(asteroid);
                if (bounds == null) continue;
                if (!bounds.overlaps(x, y, game.shipX(), game.shipY(), EnemyShotBounds.SHIP)) continue;
                write("contact", tick, order, x + bounds.centerX() - bounds.halfWidth(),
                        y + bounds.centerY() - bounds.halfHeight(), x + bounds.centerX() + bounds.halfWidth(),
                        y + bounds.centerY() + bounds.halfHeight());
            }
        }
    }

    private static final class OpeningRandom extends Random {
        private final ArrayDeque<Integer> delays = new ArrayDeque<>();
        private final ArrayDeque<Integer> widths = new ArrayDeque<>();
        private final ArrayDeque<Double> positionsAndSpeeds = new ArrayDeque<>();
        private final ArrayDeque<Integer> emitterDraws = new ArrayDeque<>();
        private boolean enabled;
        private boolean initialDelay = true;
        private boolean widthPending;
        private boolean blastObserved;
        private int coordinateDraw;
        private Runnable beforeBlast;

        OpeningRandom(BufferedReader pilot) throws Exception {
            super(123L);
            delays.add(Integer.parseInt(pilot.readLine()) - 1);
            for (String line; (line = pilot.readLine()) != null;) {
                String[] meteor = line.split(",");
                delays.add(Integer.parseInt(meteor[0]) - 1);
                // Choose the center of the source's published x-coordinate bin.
                positionsAndSpeeds.add((Double.parseDouble(meteor[1]) + 0.025 - 50) / 200);
                widths.add(Integer.parseInt(meteor[2]) / 12 - 1);
                positionsAndSpeeds.add((Double.parseDouble(meteor[3]) + 3) / 6);
                positionsAndSpeeds.add((Double.parseDouble(meteor[4]) - 2) / 4);
            }
        }

        void beginTick() {
            emitterDraws.clear();
            blastObserved = false;
        }

        @Override
        public int nextInt(int bound) {
            if (!enabled) return super.nextInt(bound);
            if (bound == 8 && !blastObserved) {
                blastObserved = true;
                beforeBlast.run();
            }
            if (bound == 5) {
                int draw = delays.isEmpty() ? super.nextInt(bound) : delays.removeFirst();
                if (!initialDelay) emitterDraws.add(draw + 1);
                initialDelay = false;
                return draw;
            }
            if (bound == 3 && widthPending) {
                widthPending = false;
                return widths.removeFirst();
            }
            return super.nextInt(bound);
        }

        @Override
        public double nextDouble() {
            if (!enabled || positionsAndSpeeds.isEmpty()) return super.nextDouble();
            // Asteroids draw x, width, x velocity and y velocity in that order.
            widthPending = coordinateDraw == 0;
            coordinateDraw = (coordinateDraw + 1) % 3;
            return positionsAndSpeeds.removeFirst();
        }
    }
}
