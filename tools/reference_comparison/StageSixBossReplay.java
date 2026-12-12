package com.genius.raidenx.sim;

import com.genius.raidenx.sim.GameSimulation.Enemy;
import com.genius.raidenx.sim.WeaponPatterns.Bounds;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** Steps the production Asteroid Belt encounter with only the source probe's HP writes and random values. */
public final class StageSixBossReplay {
    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        var result = type.getDeclaredField(name);
        result.setAccessible(true);
        return result;
    }

    private static Method method(Class<?> type, String name, Class<?>... parameters)
            throws ReflectiveOperationException {
        var result = type.getDeclaredMethod(name, parameters);
        result.setAccessible(true);
        return result;
    }

    private static void write(String record, int tick, Object... values) {
        var line = new StringBuilder(record).append(',').append(tick);
        for (Object value : values) line.append(',').append(value);
        System.out.println(line);
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 8) {
            throw new IllegalArgumentException("Expected initial wave, backdrop, clock, ship x/y, score, bombs, credits");
        }
        var random = new ApproachRandom();
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        var game = constructor.newInstance(random);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 6, Integer.parseInt(args[5]),
                Integer.parseInt(args[6]), Integer.parseInt(args[7]));
        field(GameSimulation.class, "shipX").setDouble(game, Double.parseDouble(args[3]));
        field(GameSimulation.class, "shipY").setDouble(game, Double.parseDouble(args[4]));
        // The probe waits eight ticks after the 31-tick Stage 6 control lock.
        field(GameSimulation.class, "stageTick").setInt(game, 39);
        field(GameSimulation.class, "invulnerableTicks").setInt(game, Integer.MAX_VALUE);
        field(GameSimulation.class, "scrollY").setDouble(game,
                Double.parseDouble(args[1]) - StageSixTimeline.BACKDROP_START_Y);
        method(GameSimulation.class, "enterTimelineFrame", int.class).invoke(game, Integer.parseInt(args[0]));
        var waveClock = field(GameSimulation.class, "timelineClock");
        waveClock.setDouble(game, Double.parseDouble(args[2]));
        var waveDelay = field(GameSimulation.class, "timelineDelay");
        var pool = field(GameSimulation.class, "wrappedShotCount");
        var wreckX = field(GameSimulation.class, "asteroidWreckX");
        var wreckY = field(GameSimulation.class, "asteroidWreckY");

        var originX = field(Enemy.class, "originX");
        var originY = field(Enemy.class, "originY");
        var hp = field(Enemy.class, "hp");
        var dropTicks = field(Enemy.class, "dropTicks");
        var dropInterval = field(Enemy.class, "dropInterval");
        var positionFrame = field(Enemy.class, "positionFrame");
        var asteroid = field(Enemy.class, "asteroid");
        Class<?> controllerType = asteroid.getType();
        var cachedX = field(controllerType, "cachedX");
        var cachedY = field(controllerType, "cachedY");
        var healthFrame = field(controllerType, "healthFrame");
        var hullDamaged = field(controllerType, "hullDamaged");
        var afterApproach = field(controllerType, "afterApproach");
        var openingRepeats = field(controllerType, "openingRepeats");
        var approachDraw = field(controllerType, "approachDraw");
        var aimLeft = field(controllerType, "aimLeft");
        var aimRight = field(controllerType, "aimRight");
        var rotation = field(controllerType, "rotation");
        var fanDirection = field(controllerType, "fanDirection");
        var turning = field(controllerType, "turning");
        var casts = field(controllerType, "casts");
        var detectorParentFrame = method(controllerType, "detectorParentFrame");
        var weaponGate = method(GameSimulation.class, "canTakePlayerFire", Enemy.class);
        var bombGate = method(GameSimulation.class, "canTakeBomb", Enemy.class);
        var blastGate = method(GameSimulation.class, "hasShipBlastCallback", Enemy.class);
        var damageX = method(Enemy.class, "damageX");
        var damageY = method(Enemy.class, "damageY");
        var weaponBounds = method(Enemy.class, "weaponBounds");
        Set<GameSimulation.Pickup> rubies = new HashSet<>();

        var input = new BufferedReader(new InputStreamReader(System.in));
        String line;
        int tick = 0;
        while ((line = input.readLine()) != null) {
            tick++;
            String[] probe = line.split(",", -1);
            random.beginTick(probe[0]);
            game.tick(GameSimulation.Input.NONE);
            write("state", tick, game.stageFrame(), game.scrolling(), game.scrollY() + StageSixTimeline.BACKDROP_START_Y,
                    waveClock.getDouble(game), waveDelay.getDouble(game), pool.getDouble(game), game.stageResultsFrame(),
                    game.score(), game.shipX(), game.shipY(), game.controlsEnabled());
            for (int draw : random.observed) write("draw", tick, draw);
            if (!Double.isNaN(wreckY.getDouble(game))) {
                write("wreck", tick, wreckX.getDouble(game), wreckY.getDouble(game));
            }

            Enemy boss = game.enemies().stream().filter(enemy -> enemy.type() == GameSimulation.EnemyType.BOSS6)
                    .findFirst().orElse(null);
            if (!probe[1].isEmpty()) {
                if (boss == null) throw new IllegalStateException("Boss missing for source HP write at tick " + tick);
                // The probe writes HP after the callbacks and before publishing this observation.
                hp.setDouble(boss, Double.parseDouble(probe[1]));
            }
            if (boss != null && boss.asteroidDefeatAge() > 0) {
                Object controller = asteroid.get(boss);
                write("aftermath", tick, boss.frame(), boss.age(), boss.asteroidDefeatAge(),
                        healthFrame.getInt(controller), originX.getDouble(boss), originY.getDouble(boss));
            } else if (boss != null) {
                Object controller = asteroid.get(boss);
                boolean armed = (boolean) weaponGate.invoke(null, boss);
                boolean ram = armed && CombatHitboxes.body(boss.type().symbolId(), positionFrame.getInt(boss)) != null;
                write("actor", tick, boss.frame(), boss.age(), originX.getDouble(boss), originY.getDouble(boss),
                        boss.x(), boss.y(), cachedX.getDouble(controller), cachedY.getDouble(controller), hp.getDouble(boss),
                        healthFrame.getInt(controller), detectorParentFrame.invoke(controller),
                        hullDamaged.getBoolean(controller) ? 2 : 1, afterApproach.getBoolean(controller),
                        openingRepeats.getInt(controller), approachDraw.getInt(controller), aimLeft.getDouble(controller),
                        aimRight.getDouble(controller), dropTicks.getInt(boss), dropInterval.getDouble(boss),
                        armed, bombGate.invoke(null, boss), blastGate.invoke(null, boss), ram,
                        rotation.getDouble(controller), fanDirection.getDouble(controller), turning.getInt(controller));
                Bounds bounds = (Bounds) weaponBounds.invoke(boss);
                if (bounds != null && armed) {
                    double x = (double) damageX.invoke(boss) + bounds.centerX();
                    double y = (double) damageY.invoke(boss) + bounds.centerY();
                    write("bounds", tick, x - bounds.halfWidth(), y - bounds.halfHeight(),
                            x + bounds.halfWidth(), y + bounds.halfHeight());
                }
                for (Object entry : (Iterable<?>) casts.get(controller)) {
                    var cast = (EnemyShotCast.Launch) entry;
                    write("cast", tick, cast.symbol, cast.x, cast.y, cast.direction);
                }
            }
            for (var event : game.eventPositions()) {
                if (event.event() == GameSimulation.Event.ENEMY_DESTROYED && event.symbolId() == 887) {
                    write("death", tick, event.attachmentX(), event.attachmentY(), event.actorAge());
                } else if (event.event() == GameSimulation.Event.ASTEROID_SHOT) {
                    write("shot_cue", tick);
                }
            }
            for (var pickup : game.pickups()) {
                if (pickup.type() == GameSimulation.PickupType.RUBY && rubies.add(pickup)) {
                    write("ruby", tick);
                }
            }
        }
    }

    private static final class ApproachRandom extends Random {
        private final List<Integer> observed = new ArrayList<>(1);
        private int expected;

        ApproachRandom() { super(42); }

        void beginTick(String expected) {
            this.expected = expected.isEmpty() ? -1 : Integer.parseInt(expected);
            observed.clear();
        }

        @Override
        public int nextInt(int bound) {
            if (bound != 12) return super.nextInt(bound);
            int value = observed.isEmpty() && expected >= 0 ? expected : super.nextInt(bound);
            observed.add(value);
            return value;
        }
    }
}
