import com.genius.raidenx.sim.GameSimulation;
import com.genius.raidenx.sim.GameSimulation.Enemy;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Field;

public final class StageFourBossReplay {
    private static String actorName(Enemy enemy) {
        switch (enemy.type()) {
            case BOSS4A: return "a";
            case BOSS4B: return "b";
            case ENGINE: return enemy.x() < 150 ? "left" : "right";
            default: return "";
        }
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    public static void main(String[] args) throws Exception {
        int firstWave = Integer.parseInt(args[0]);
        int seedTick = Integer.parseInt(args[1]);
        int lastTick = Integer.parseInt(args[2]);
        double initialScroll = Double.parseDouble(args[3]);
        var game = new GameSimulation(42);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 4, 0, 3, 15);
        field(GameSimulation.class, "invulnerableTicks").setInt(game, lastTick + 1);
        field(GameSimulation.class, "scrollY").setDouble(game, initialScroll);
        var enterFrame = GameSimulation.class.getDeclaredMethod("enterTimelineFrame", int.class);
        var applyDamage = GameSimulation.class.getDeclaredMethod("applyContactDamage", Enemy.class, double.class);
        enterFrame.setAccessible(true);
        applyDamage.setAccessible(true);
        enterFrame.invoke(game, firstWave);

        var positionFrame = field(Enemy.class, "positionFrame");
        var originY = field(Enemy.class, "originY");
        var hp = field(Enemy.class, "hp");
        var callbackTick = field(Enemy.class, "damageCallbackTick");
        var shipX = field(GameSimulation.class, "shipX");
        var shipY = field(GameSimulation.class, "shipY");
        var scrolling = field(GameSimulation.class, "scrolling");
        var bossDefeated = field(GameSimulation.class, "fourthBossDefeated");
        var sourcePositions = new BufferedReader(new InputStreamReader(System.in));
        for (int tick = 1; tick <= lastTick; tick++) {
            String[] position = sourcePositions.readLine().split(",");
            shipX.setDouble(game, Double.parseDouble(position[0]));
            shipY.setDouble(game, Double.parseDouble(position[1]));
            game.tick(GameSimulation.Input.NONE);
            if (tick == seedTick) {
                String target = firstWave == 106 ? "a" : "b";
                Enemy boss = game.enemies().stream().filter(enemy -> actorName(enemy).equals(target)).findFirst()
                        .orElseThrow(() -> new IllegalStateException("Boss missing at the source HP seed"));
                applyDamage.invoke(game, boss, hp.getDouble(boss));
            }
            System.out.println("state," + tick + "," + game.stageFrame() + "," + scrolling.getBoolean(game)
                    + "," + game.scrollY() + "," + bossDefeated.getBoolean(game) + "," + game.stageResultsFrame()
                    + "," + game.score());
            for (Enemy enemy : game.enemies()) {
                String actor = actorName(enemy);
                if (actor.isEmpty()) continue;
                System.out.println("actor," + tick + "," + actor + "," + positionFrame.getInt(enemy)
                        + "," + originY.getDouble(enemy) + "," + enemy.y() + "," + (callbackTick.getInt(enemy) > 0)
                        + "," + hp.getDouble(enemy));
            }
            for (var shot : game.projectiles()) {
                if (shot.type() != GameSimulation.ProjectileType.ENEMY || shot.age() != 1) continue;
                System.out.println("shot," + tick + "," + shot.symbolId() + "," + shot.x() + "," + shot.y()
                        + "," + shot.rotation());
            }
            for (var event : game.eventPositions()) {
                if (event.event() != GameSimulation.Event.ENEMY_DESTROYED) continue;
                System.out.println("death," + tick + "," + event.symbolId() + "," + event.x() + "," + event.y());
            }
        }
    }
}
