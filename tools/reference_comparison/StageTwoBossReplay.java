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

/** Replays source positions, exact shot-seven draws, and the two explicit HP interventions. */
public final class StageTwoBossReplay {
    private static final int SYMBOL = 598;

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
        int wave = Integer.parseInt(args[0]);
        double sourceBackdrop = Double.parseDouble(args[1]);
        double waveClock = Double.parseDouble(args[2]);
        ReplayRandom random = new ReplayRandom(42);
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        var game = constructor.newInstance(random);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 2, 0, 3, 15);
        field(GameSimulation.class, "shipX").setDouble(game, Double.parseDouble(args[3]));
        field(GameSimulation.class, "shipY").setDouble(game, Double.parseDouble(args[4]));
        field(GameSimulation.class, "invulnerableTicks").setInt(game, Integer.MAX_VALUE);
        field(GameSimulation.class, "scrollY").setDouble(game, StageTwoTimeline.SCROLL_END + sourceBackdrop);
        method(GameSimulation.class, "enterTimelineFrame", int.class).invoke(game, wave);
        field(GameSimulation.class, "timelineClock").setDouble(game, waveClock);

        var bossDefeated = field(GameSimulation.class, "secondBossDefeated");
        var fastScroll = field(GameSimulation.class, "stageTwoFast");
        var originX = field(Enemy.class, "originX");
        var originY = field(Enemy.class, "originY");
        var positionFrame = field(Enemy.class, "positionFrame");
        var hp = field(Enemy.class, "hp");
        var basalt = field(Enemy.class, "basalt");
        var weaponGate = method(GameSimulation.class, "canTakePlayerFire", Enemy.class);
        var bombGate = method(GameSimulation.class, "canTakeBomb", Enemy.class);
        var blastGate = method(GameSimulation.class, "hasShipBlastCallback", Enemy.class);
        var damageX = method(Enemy.class, "damageX");
        var damageY = method(Enemy.class, "damageY");
        var weaponBounds = method(Enemy.class, "weaponBounds");
        Set<GameSimulation.Pickup> seenRubies = new HashSet<>();
        Set<Integer> seenFighters = new HashSet<>();

        var input = new BufferedReader(new InputStreamReader(System.in));
        String line;
        int tick = 0;
        while ((line = input.readLine()) != null) {
            tick++;
            String[] pilot = line.split(",", -1);
            random.beginTick(pilot[1]);
            game.tick(GameSimulation.Input.NONE);
            System.out.println("draws," + tick + "," + random.drawCount);

            Enemy boss = game.enemies().stream().filter(enemy -> enemy.type().symbolId() == SYMBOL)
                    .findFirst().orElse(null);
            if (!pilot[0].isEmpty()) {
                if (boss == null) throw new IllegalStateException("Missing boss at HP intervention " + tick);
                // The source probe writes HP directly, with no weapon hit or flash.
                hp.setDouble(boss, Double.parseDouble(pilot[0]));
            }
            System.out.println("state," + tick + "," + game.stageFrame() + "," + game.scrolling()
                    + "," + (game.scrollY() - StageTwoTimeline.SCROLL_END) + "," + bossDefeated.getBoolean(game)
                    + "," + game.stageResultsFrame() + "," + game.score() + "," + fastScroll.getBoolean(game)
                    + "," + game.shipX() + "," + game.shipY());

            if (boss != null && !bossDefeated.getBoolean(game)) {
                var controller = (BasaltCityBoss) basalt.get(boss);
                boolean armed = (boolean) weaponGate.invoke(null, boss);
                boolean ram = armed && CombatHitboxes.body(SYMBOL, positionFrame.getInt(boss)) != null;
                System.out.println("actor," + tick + "," + boss.frame() + "," + boss.age() + ","
                        + originX.getDouble(boss) + "," + originY.getDouble(boss) + "," + boss.x() + "," + boss.y()
                        + "," + controller.cachedX + "," + controller.cachedY + "," + hp.getDouble(boss) + ","
                        + controller.detectorFrame + "," + controller.detectorParentFrame() + ","
                        + boss.damagedAppearance() + "," + armed + "," + bombGate.invoke(null, boss) + ","
                        + blastGate.invoke(null, boss) + "," + ram);
                Bounds hitbox = (Bounds) weaponBounds.invoke(boss);
                if (hitbox != null && armed) {
                    double x = (double) damageX.invoke(boss) + hitbox.centerX();
                    double y = (double) damageY.invoke(boss) + hitbox.centerY();
                    System.out.println("bounds," + tick + "," + (x - hitbox.halfWidth()) + ","
                            + (y - hitbox.halfHeight()) + "," + (x + hitbox.halfWidth()) + ","
                            + (y + hitbox.halfHeight()));
                }
                for (var cast : controller.casts) {
                    System.out.println("cast," + tick + "," + cast.symbol + "," + cast.x + "," + cast.y
                            + "," + cast.direction);
                }
            }
            for (var event : game.eventPositions()) {
                if (event.event() == GameSimulation.Event.ENEMY_DESTROYED && event.symbolId() == SYMBOL) {
                    System.out.println("death," + tick + "," + event.x() + "," + event.attachmentY());
                }
            }
            for (Enemy enemy : game.enemies()) {
                if (enemy.type() == GameSimulation.EnemyType.FPLANE2 && seenFighters.add(enemy.id())) {
                    System.out.println("helper," + tick + "," + originX.getDouble(enemy)
                            + "," + originY.getDouble(enemy));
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

        ReplayRandom(long seed) {
            super(seed);
        }

        void beginTick(String headings) {
            drawCount = 0;
            draws.clear();
            if (!headings.isEmpty()) {
                for (String heading : headings.split(";")) {
                    draws.add(Double.parseDouble(heading) / 360.0);
                }
            }
        }

        @Override
        public double nextDouble() {
            drawCount++;
            Double value = draws.pollFirst();
            return value == null ? super.nextDouble() : value;
        }
    }
}
