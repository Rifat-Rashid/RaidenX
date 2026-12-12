package com.genius.raidenx.sim;

import com.genius.raidenx.sim.GameSimulation.Enemy;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Runs the port against the same wave seek, pilot samples, and defeat used by the Ruffle probe. */
public final class StageThreeBossReplay {
    private static final int SYMBOL = 658;
    private static final int RECOVERY_GATE_TICKS = 87;

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        var field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Method method(Class<?> type, String name, Class<?>... parameters)
            throws ReflectiveOperationException {
        var method = type.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    public static void main(String[] args) throws Exception {
        int firstWave = Integer.parseInt(args[0]);
        int defeatSeedTick = Integer.parseInt(args[1]);
        double sourceBackdrop = Double.parseDouble(args[2]);
        var game = new GameSimulation(42);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 3, 0, 3, 15);
        field(GameSimulation.class, "invulnerableTicks").setInt(game, Integer.MAX_VALUE);
        field(GameSimulation.class, "scrollY").setDouble(game, StageThreeTimeline.SCROLL_END + sourceBackdrop);
        method(GameSimulation.class, "enterTimelineFrame", int.class).invoke(game, firstWave);
        // The source wave controller counts the same tick on which the probe seeks frame 145.
        field(GameSimulation.class, "timelineClock").setDouble(game, StageThreeTimeline.CLOCK_INCREMENT);

        var applyDamage = method(GameSimulation.class, "applyContactDamage", Enemy.class, double.class);
        var weaponGate = method(GameSimulation.class, "canTakePlayerFire", Enemy.class);
        var bombGate = method(GameSimulation.class, "canTakeBomb", Enemy.class);
        var blastGate = method(GameSimulation.class, "hasShipBlastCallback", Enemy.class);
        var positionFrame = field(Enemy.class, "positionFrame");
        var originY = field(Enemy.class, "originY");
        var hp = field(Enemy.class, "hp");
        var rocky = field(Enemy.class, "rocky");
        var shipX = field(GameSimulation.class, "shipX");
        var shipY = field(GameSimulation.class, "shipY");
        var deathTicks = field(GameSimulation.class, "deathTicks");
        var bossDefeated = field(GameSimulation.class, "thirdBossDefeated");

        var input = new BufferedReader(new InputStreamReader(System.in));
        String line;
        int tick = 0;
        while ((line = input.readLine()) != null) {
            tick++;
            String[] pilot = line.split(",");
            shipX.setDouble(game, Double.parseDouble(pilot[0]));
            shipY.setDouble(game, Double.parseDouble(pilot[1]));
            // After the scripted boss defeat, replay only the source ship-ready gate. Freeze
            // recovery before the blast/respawn triggers to avoid injecting unrelated damage.
            if (tick > defeatSeedTick) deathTicks.setInt(game, pilot[2].equals("3") ? 0 : RECOVERY_GATE_TICKS);
            game.tick(GameSimulation.Input.NONE);

            Enemy boss = null;
            for (Enemy enemy : game.enemies()) {
                if (enemy.type() == GameSimulation.EnemyType.BOSS3) {
                    boss = enemy;
                    break;
                }
            }
            if (tick == defeatSeedTick) {
                if (boss == null) throw new IllegalStateException("Boss missing at the source HP seed");
                applyDamage.invoke(game, boss, hp.getDouble(boss));
            }
            System.out.println("state," + tick + "," + game.stageFrame() + "," + game.scrolling()
                    + "," + (game.scrollY() - StageThreeTimeline.SCROLL_END) + "," + bossDefeated.getBoolean(game)
                    + "," + game.stageResultsFrame() + "," + game.score());
            if (boss != null && !bossDefeated.getBoolean(game)) {
                var controller = (RockyHarbourBoss) rocky.get(boss);
                int activeFrame = positionFrame.getInt(boss);
                double previousLocalY = controller.cachedY;
                boolean armed = (boolean) weaponGate.invoke(null, boss);
                System.out.println("boss," + tick + "," + boss.frame() + "," + activeFrame + "," + boss.age()
                        + "," + boss.x() + "," + originY.getDouble(boss) + "," + boss.y()
                        + "," + previousLocalY + "," + controller.bearing + "," + boss.turretRotation()
                        + "," + armed + "," + bombGate.invoke(null, boss)
                        + "," + blastGate.invoke(null, boss) + "," + (CombatHitboxes.body(SYMBOL, activeFrame) != null));
                if (armed) {
                    // In the Ruffle callback the detector reads the actor before its movement action.
                    var bounds = CombatHitboxes.enemy(SYMBOL, activeFrame);
                    if (bounds != null) {
                        double centerX = boss.x() + bounds.centerX();
                        double centerY = previousLocalY * CombatHitboxes.BOSS3_STAGE_Y_SCALE + bounds.centerY();
                        System.out.println("bounds," + tick + "," + (centerX - bounds.halfWidth()) + ","
                                + (centerY - bounds.halfHeight()) + "," + (centerX + bounds.halfWidth()) + ","
                                + (centerY + bounds.halfHeight()));
                    }
                }
                for (var cast : controller.casts) {
                    System.out.println("cast," + tick + "," + cast.symbol + "," + cast.x + "," + cast.y
                            + "," + cast.direction);
                }
            }
            for (var event : game.eventPositions()) {
                if (event.event() == GameSimulation.Event.ENEMY_DESTROYED && event.symbolId() == SYMBOL) {
                    System.out.println("death," + tick + "," + event.x() + "," + event.y());
                }
            }
            for (var pickup : game.pickups()) {
                if (pickup.type() == GameSimulation.PickupType.RUBY && pickup.age() <= 1) {
                    System.out.println("ruby," + tick + "," + pickup.x() + "," + pickup.y());
                }
            }
        }
    }
}
