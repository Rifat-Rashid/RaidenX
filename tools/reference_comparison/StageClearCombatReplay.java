import com.genius.raidenx.sim.GameSimulation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.stream.Collectors;

public final class StageClearCombatReplay {
    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Method method(String name, Class<?>... parameters) throws ReflectiveOperationException {
        Method method = GameSimulation.class.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    private static GameSimulation.Enemy spawn(GameSimulation game, GameSimulation.EnemyType type,
                                              double x, double y, int frame) throws ReflectiveOperationException {
        method("spawnEnemy", GameSimulation.EnemyType.class, double.class, double.class).invoke(game, type, x, y);
        GameSimulation.Enemy enemy = game.enemies().get(game.enemies().size() - 1);
        for (String key : new String[] {"x", "originX"}) field(GameSimulation.Enemy.class, key).setDouble(enemy, x);
        for (String key : new String[] {"y", "originY"}) field(GameSimulation.Enemy.class, key).setDouble(enemy, y);
        // The observer publishes this pose after entry. The port tracks the next pose separately.
        field(GameSimulation.Enemy.class, "frame").setInt(enemy, frame + 1);
        field(GameSimulation.Enemy.class, "positionFrame").setInt(enemy, frame);
        return enemy;
    }

    private static Double projectileY(GameSimulation game, GameSimulation.ProjectileType type) {
        for (GameSimulation.Projectile projectile : game.projectiles()) {
            if (projectile.type() == type) return projectile.y();
        }
        return null;
    }

    public static void main(String[] args) throws ReflectiveOperationException {
        int firstTick = Integer.parseInt(args[0]);
        int clearTick = Integer.parseInt(args[1]);
        int fireTick = Integer.parseInt(args[2]);
        int lastTick = Integer.parseInt(args[3]);
        int hp = Integer.parseInt(args[4]);
        boolean initializedShot = Boolean.parseBoolean(args[5]);
        int tankFrame = Integer.parseInt(args[6]);
        int flyFrame = Integer.parseInt(args[7]);
        double enemyShotY = Double.parseDouble(args[8]);
        GameSimulation game = new GameSimulation();
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 2, 15);
        field(GameSimulation.class, "commonMedals").setInt(game, 1);
        field(GameSimulation.class, "rareMedals").setInt(game, 2);
        field(GameSimulation.class, "shipX").setDouble(game, 150);
        field(GameSimulation.class, "shipY").setDouble(game, 250);
        field(GameSimulation.class, "scrollY").setDouble(game, 4054);
        field(GameSimulation.class, "authoredFrame").setInt(game, 115);
        field(GameSimulation.class, "invulnerableTicks").setInt(game, 0);

        GameSimulation.Enemy tank = null;
        GameSimulation.Enemy fly = null;
        Field hitPoints = field(GameSimulation.Enemy.class, "hp");
        Field nativeTick = field(GameSimulation.class, "stageTick");
        Field deathTicks = field(GameSimulation.class, "deathTicks");
        for (int tick = firstTick; tick <= lastTick; ++tick) {
            if (tick > clearTick) game.tick(GameSimulation.Input.NONE);
            if (tick == clearTick) {
                nativeTick.setInt(game, tick);
                method("clearStage").invoke(game);
            }
            if (tick == fireTick) {
                tank = spawn(game, GameSimulation.EnemyType.GTANK, 150, 105, tankFrame);
                hitPoints.setDouble(tank, hp);
                fly = spawn(game, GameSimulation.EnemyType.FLY, 36, 65, flyFrame);
                method("launchVulcanGroup", int.class, int.class, int.class).invoke(game, 1, 0, 1);
                method("shootEnemy", double.class, double.class, double.class, int.class, double.class)
                        .invoke(game, 150, enemyShotY, 180, 220, 1);
                if (initializedShot) {
                    // Ruffle has already run the new wrapper's frame 1 at this observer sample.
                    GameSimulation.Projectile shot = game.projectiles().get(game.projectiles().size() - 1);
                    field(GameSimulation.Projectile.class, "age").setInt(shot, 1);
                }
            }
            String events = game.events().stream().map(GameSimulation.Event::name).collect(Collectors.joining("|"));
            boolean tankActive = tank != null && game.enemies().contains(tank);
            boolean flyActive = fly != null && game.enemies().contains(fly);
            System.out.printf(Locale.ROOT, "%d,%d,%.8f,%.8f,%d,%d,%d,%d,%s,%s,%s,%s,%s,%s%n",
                    tick, game.stageResultsFrame(), game.shipX(), game.shipY(), deathTicks.getInt(game),
                    game.score(), game.bombs(), game.credits(),
                    tank == null ? null : hitPoints.getDouble(tank),
                    tank == null ? null : tankActive,
                    flyActive ? fly.y() : null,
                    projectileY(game, GameSimulation.ProjectileType.VULCAN),
                    projectileY(game, GameSimulation.ProjectileType.ENEMY), events);
        }
    }
}
