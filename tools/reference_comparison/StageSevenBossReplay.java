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

/** Steps the production Battleship encounter with the source's scripted HP writes and lottery values. */
public final class StageSevenBossReplay {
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
        if (args.length != 9) {
            throw new IllegalArgumentException("Expected initial wave, backdrop, clock, ship x/y, score, bombs, credits and wave delay");
        }
        var random = new ApproachRandom();
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        var game = constructor.newInstance(random);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 7, Integer.parseInt(args[5]),
                Integer.parseInt(args[6]), Integer.parseInt(args[7]));
        field(GameSimulation.class, "shipX").setDouble(game, Double.parseDouble(args[3]));
        field(GameSimulation.class, "shipY").setDouble(game, Double.parseDouble(args[4]));
        field(GameSimulation.class, "invulnerableTicks").setInt(game, Integer.MAX_VALUE);
        field(GameSimulation.class, "scrollY").setDouble(game,
                Double.parseDouble(args[1]) - StageSevenTimeline.BACKDROP_START_Y);
        method(GameSimulation.class, "enterTimelineFrame", int.class).invoke(game, Integer.parseInt(args[0]));
        var waveClock = field(GameSimulation.class, "timelineClock");
        waveClock.setDouble(game, Double.parseDouble(args[2]));
        var waveDelay = field(GameSimulation.class, "timelineDelay");
        waveDelay.setDouble(game, Double.parseDouble(args[8]));
        var pool = field(GameSimulation.class, "wrappedShotCount");

        var originX = field(Enemy.class, "originX");
        var originY = field(Enemy.class, "originY");
        var hp = field(Enemy.class, "hp");
        var dropTicks = field(Enemy.class, "dropTicks");
        var dropInterval = field(Enemy.class, "dropInterval");
        var positionFrame = field(Enemy.class, "positionFrame");
        var battleship = field(Enemy.class, "battleship");
        Class<?> controllerType = battleship.getType();
        var cachedX = field(controllerType, "cachedX");
        var cachedY = field(controllerType, "cachedY");
        var healthFrame = field(controllerType, "healthFrame");
        var hullDeployed = field(controllerType, "hullDeployed");
        var defeatAge = field(controllerType, "defeatAge");
        var approachDraw = field(controllerType, "approachDraw");
        var aimLeft = field(controllerType, "aimLeft");
        var aimRight = field(controllerType, "aimRight");
        var sweepAngle = field(controllerType, "sweepAngle");
        var rightSweepAngle = field(controllerType, "rightSweepAngle");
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
            write("state", tick, game.stageFrame(), game.scrolling(), game.scrollY() + StageSevenTimeline.BACKDROP_START_Y,
                    waveClock.getDouble(game), waveDelay.getDouble(game), pool.getDouble(game), game.stageResultsFrame(),
                    game.score(), game.shipX(), game.shipY(), game.controlsEnabled(), game.bombs(), game.credits());
            for (int draw : random.observed) write("draw", tick, draw);

            Enemy boss = game.enemies().stream().filter(enemy -> enemy.type() == GameSimulation.EnemyType.BOSS7)
                    .findFirst().orElse(null);
            if (!probe[1].isEmpty()) {
                if (boss == null) throw new IllegalStateException("Boss missing for source HP write at tick " + tick);
                // The original probe writes the HP after that tick's callbacks.
                hp.setDouble(boss, Double.parseDouble(probe[1]));
            }
            if (boss != null) {
                Object controller = battleship.get(boss);
                Bounds bounds = (Bounds) weaponBounds.invoke(boss);
                boolean armed = (boolean) weaponGate.invoke(null, boss);
                boolean bomb = (boolean) bombGate.invoke(null, boss);
                boolean blast = (boolean) blastGate.invoke(null, boss);
                boolean ram = bomb && bounds != null && CombatHitboxes.body(boss.type().symbolId(),
                        positionFrame.getInt(boss)) != null;
                if (defeatAge.getInt(controller) > 0) {
                    write("aftermath", tick, boss.frame(), boss.age(), defeatAge.getInt(controller),
                            healthFrame.getInt(controller), originX.getDouble(boss), originY.getDouble(boss));
                    write("aftermath_gates", tick, armed, bomb, blast, ram,
                            detectorParentFrame.invoke(controller), boss.turretRotation());
                } else {
                    write("actor", tick, boss.frame(), boss.age(), originX.getDouble(boss), originY.getDouble(boss),
                            boss.x(), boss.y(), cachedX.getDouble(controller), cachedY.getDouble(controller), hp.getDouble(boss),
                            healthFrame.getInt(controller), detectorParentFrame.invoke(controller),
                            hullDeployed.getBoolean(controller) ? 2 : 1, approachDraw.getInt(controller),
                            aimLeft.getDouble(controller), aimRight.getDouble(controller), boss.turretRotation(),
                            sweepAngle.getDouble(controller), rightSweepAngle.getDouble(controller), dropTicks.getInt(boss),
                            dropInterval.getDouble(boss), armed, bomb, blast, ram);
                    for (Object entry : (Iterable<?>) casts.get(controller)) {
                        var cast = (EnemyShotCast.Launch) entry;
                        write("cast", tick, cast.symbol, cast.x, cast.y, cast.direction);
                    }
                }
                if (bounds != null && armed) {
                    double x = (double) damageX.invoke(boss) + bounds.centerX();
                    double y = (double) damageY.invoke(boss) + bounds.centerY();
                    write("bounds", tick, x - bounds.halfWidth(), y - bounds.halfHeight(),
                            x + bounds.halfWidth(), y + bounds.halfHeight());
                }
            }
            for (var event : game.eventPositions()) {
                if (event.event() == GameSimulation.Event.ENEMY_DESTROYED && event.symbolId() == 960) {
                    write("death", tick, event.attachmentX(), event.attachmentY(), event.actorAge());
                } else if (event.event() == GameSimulation.Event.BATTLESHIP_SHOT) {
                    write("shot_cue", tick);
                }
            }
            for (var pickup : game.pickups()) {
                if (pickup.type() == GameSimulation.PickupType.RUBY && rubies.add(pickup)) write("ruby", tick);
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
            if (bound != 9) return super.nextInt(bound);
            int value = observed.isEmpty() && expected >= 0 ? expected : super.nextInt(bound);
            observed.add(value);
            return value;
        }
    }
}
