package com.genius.raidenx.sim;

import com.genius.raidenx.sim.GameSimulation.Enemy;
import com.genius.raidenx.sim.WeaponPatterns.Bounds;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/** Runs the production simulation with the encounter setup and explicit Ruffle probe interventions. */
public final class StageFiveBossReplay {
    private static final Set<Integer> FACTORY_BOSSES = Set.of(790, 797, 810);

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

    public static void main(String[] args) throws Exception {
        if (args.length != 8) throw new IllegalArgumentException("Expected initial wave, backdrop, clock, ship x/y, score, bombs, credits");
        int initialWave = Integer.parseInt(args[0]);
        double backdrop = Double.parseDouble(args[1]);
        ReplayRandom random = new ReplayRandom();
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        var game = constructor.newInstance(random);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 5, Integer.parseInt(args[5]),
                Integer.parseInt(args[6]), Integer.parseInt(args[7]));
        field(GameSimulation.class, "shipX").setDouble(game, Double.parseDouble(args[3]));
        field(GameSimulation.class, "shipY").setDouble(game, Double.parseDouble(args[4]));
        field(GameSimulation.class, "invulnerableTicks").setInt(game, Integer.MAX_VALUE);
        field(GameSimulation.class, "scrollY").setDouble(game, StageFiveTimeline.SCROLL_END + backdrop);
        var seekWave = method(GameSimulation.class, "enterTimelineFrame", int.class);
        seekWave.invoke(game, initialWave);
        field(GameSimulation.class, "timelineClock").setDouble(game, Double.parseDouble(args[2]));

        var bossDefeated = field(GameSimulation.class, "fifthBossDefeated");
        var originX = field(Enemy.class, "originX");
        var originY = field(Enemy.class, "originY");
        var hp = field(Enemy.class, "hp");
        var dropTicks = field(Enemy.class, "dropTicks");
        var dropInterval = field(Enemy.class, "dropInterval");
        var factory = field(Enemy.class, "factory");
        var controllerType = factory.getType();
        var cachedX = field(controllerType, "cachedX");
        var cachedY = field(controllerType, "cachedY");
        var healthFrame = field(controllerType, "healthFrame");
        var detectorParentFrame = method(controllerType, "detectorParentFrame");
        var casts = field(controllerType, "casts");
        var positionFrame = field(Enemy.class, "positionFrame");
        var waveTakeoff = field(GameSimulation.class, "factoryTakeoffClock");
        var weaponGate = method(GameSimulation.class, "canTakePlayerFire", Enemy.class);
        var bombGate = method(GameSimulation.class, "canTakeBomb", Enemy.class);
        var blastGate = method(GameSimulation.class, "hasShipBlastCallback", Enemy.class);
        var damageX = method(Enemy.class, "damageX");
        var damageY = method(Enemy.class, "damageY");
        var weaponBounds = method(Enemy.class, "weaponBounds");
        Set<GameSimulation.Pickup> seenRubies = new HashSet<>();

        var input = new BufferedReader(new InputStreamReader(System.in));
        String line;
        int tick = 0;
        while ((line = input.readLine()) != null) {
            tick++;
            // The source observer records the state after its explicit probe writes.
            String[] pilot = line.split(",", -1);
            random.beginTick(pilot[0]);
            if (Boolean.parseBoolean(pilot[3])) {
                System.out.println("continue," + tick + "," + game.advanceStage());
            }
            game.tick(GameSimulation.Input.NONE);
            if (!pilot[1].isEmpty()) {
                for (String write : pilot[1].split(";")) {
                    String[] pair = write.split("=");
                    int symbol = Integer.parseInt(pair[0]);
                    int sampleTick = tick;
                    Enemy target = game.enemies().stream().filter(enemy -> enemy.type().symbolId() == symbol)
                            .findFirst().orElseThrow(() -> new IllegalStateException(
                                    "Missing boss " + symbol + " for source HP intervention at tick " + sampleTick));
                    hp.setDouble(target, Double.parseDouble(pair[1]));
                }
            }
            if (!pilot[2].isEmpty()) seekWave.invoke(game, Integer.parseInt(pilot[2]));
            double backgroundY = game.scrollY() - StageFiveTimeline.SCROLL_END;
            if (game.stageNumber() == 6) backgroundY = game.scrollY() + StageSixTimeline.BACKDROP_START_Y;
            System.out.println("state," + tick + "," + game.stageFrame() + "," + game.scrolling() + "," + backgroundY
                    + "," + bossDefeated.getBoolean(game) + "," + game.stageResultsFrame() + "," + game.score()
                    + "," + game.shipX() + "," + game.shipY() + "," + game.stageFiveBackdropVisible()
                    + "," + game.stageFiveInteriorVisible() + "," + game.takeoffFrame() + "," + game.stageNumber()
                    + "," + game.controlsEnabled() + "," + game.bombs() + "," + game.credits()
                    + "," + (waveTakeoff.getDouble(game) >= 30));
            System.out.println("draws," + tick + "," + random.drawCount);

            for (Enemy enemy : game.enemies()) {
                int symbol = enemy.type().symbolId();
                if (!FACTORY_BOSSES.contains(symbol)) continue;
                Object controller = factory.get(enemy);
                boolean armed = (boolean) weaponGate.invoke(null, enemy);
                boolean ram = armed && CombatHitboxes.body(symbol, positionFrame.getInt(enemy)) != null;
                System.out.println("actor," + tick + "," + symbol + "," + enemy.frame() + "," + enemy.age()
                        + "," + originX.getDouble(enemy) + "," + originY.getDouble(enemy) + "," + enemy.x()
                        + "," + enemy.y() + "," + cachedX.getDouble(controller) + "," + cachedY.getDouble(controller)
                        + "," + hp.getDouble(enemy) + "," + healthFrame.getInt(controller)
                        + "," + detectorParentFrame.invoke(controller) + "," + enemy.damagedAppearance()
                        + "," + armed + "," + bombGate.invoke(null, enemy) + "," + blastGate.invoke(null, enemy)
                        + "," + ram + "," + dropTicks.getInt(enemy) + "," + dropInterval.getDouble(enemy));
                Bounds bounds = (Bounds) weaponBounds.invoke(enemy);
                if (bounds != null && armed) {
                    double x = (double) damageX.invoke(enemy) + bounds.centerX();
                    double y = (double) damageY.invoke(enemy) + bounds.centerY();
                    System.out.println("bounds," + tick + "," + symbol + "," + (x - bounds.halfWidth()) + ","
                            + (y - bounds.halfHeight()) + "," + (x + bounds.halfWidth()) + ","
                            + (y + bounds.halfHeight()));
                }
                for (Object entry : (Iterable<?>) casts.get(controller)) {
                    var cast = (EnemyShotCast.Launch) entry;
                    System.out.println("cast," + tick + "," + symbol + "," + cast.symbol + "," + cast.x + ","
                            + cast.y + "," + cast.direction);
                }
            }
            for (var event : game.eventPositions()) {
                if (event.event() == GameSimulation.Event.ENEMY_DESTROYED && FACTORY_BOSSES.contains(event.symbolId())) {
                    System.out.println("death," + tick + "," + event.symbolId() + "," + event.attachmentX()
                            + "," + event.attachmentY());
                }
            }
            for (var pickup : game.pickups()) {
                if (pickup.type() == GameSimulation.PickupType.RUBY && seenRubies.add(pickup)) {
                    System.out.println("ruby," + tick + "," + pickup.x() + "," + pickup.y());
                }
            }
        }
    }

    private static final class ReplayRandom extends Random {
        private final ArrayDeque<Double> draws = new ArrayDeque<>();
        private int drawCount;

        ReplayRandom() {
            super(42);
        }

        void beginTick(String headings) {
            drawCount = 0;
            draws.clear();
            if (!headings.isEmpty()) {
                for (String heading : headings.split(";")) draws.add(Double.parseDouble(heading) / 360);
            }
        }

        @Override
        public double nextDouble() {
            drawCount++;
            Double sourceDraw = draws.pollFirst();
            return sourceDraw == null ? super.nextDouble() : sourceDraw;
        }
    }
}
