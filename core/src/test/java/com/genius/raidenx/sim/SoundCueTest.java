package com.genius.raidenx.sim;

import com.genius.raidenx.sim.GameSimulation.EnemyType;
import com.genius.raidenx.sim.GameSimulation.Event;
import com.genius.raidenx.sim.GameSimulation.Input;
import com.genius.raidenx.sim.WeaponInventory.Primary;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

import static com.genius.raidenx.sim.GameSimulation.Difficulty.NORMAL;
import static org.junit.Assert.assertEquals;

public final class SoundCueTest {
    private static final Input FIRE = new Input(false, false, false, false, true, false);

    @Test public void eachLaserControllerStartsOneCueOnItsFirstLane() {
        for (int level = 1; level <= 8; level++) {
            GameSimulation game = armed(Primary.LASER, level);
            for (int tick = 1; tick <= 12; tick++) {
                game.tick(FIRE);
                assertEquals("level " + level + " tick " + tick, tick == 1 ? 1 : 0, cues(game, Event.LASER_FIRE));
                assertEquals(0, cues(game, Event.FIRE));
                if (tick == 1) assertEquals(1, game.projectiles().size());
            }
            assertEquals(WeaponPatterns.laser(level).length, game.projectiles().size());
        }
    }

    @Test public void endingSoundPrecedesTheAwardAndDoesNotRepeat() {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(NORMAL, 9, 700, 3, 15, 2);
        int sounds = 0, awards = 0;
        for (int tick = 0; tick < 1300; tick++) {
            game.tick(Input.NONE);
            if (cues(game, Event.ENDING_BONUS_SOUND) > 0) {
                assertEquals(140, game.endingBonusFrame());
                assertEquals(700, game.score());
                sounds += cues(game, Event.ENDING_BONUS_SOUND);
            }
            if (cues(game, Event.ENDING_BONUS) > 0) {
                assertEquals(175, game.endingBonusFrame());
                assertEquals(2_000_700, game.score());
                awards += cues(game, Event.ENDING_BONUS);
            }
        }
        assertEquals(1, sounds);
        assertEquals(1, awards);
    }

    @Test public void firstBossUsesItsOwnAnimationAndVolleyFrames() throws Exception {
        checkBoss(EnemyType.BOSS1A, 500,
                List.of(21, 41, 81, 101, 181, 201, 281, 301, 450, 470), List.of(261), 442,
                List.of(31, 61, 91, 121, 151, 181, 339, 345, 351, 357, 363, 441, 471));
        checkBoss(EnemyType.BOSS1B, 628,
                List.of(21, 41, 81, 101, 243, 263, 343, 363, 443, 463, 545, 565), List.of(61, 525), 223,
                List.of(31, 139, 145, 151, 157, 163, 222, 252, 282, 312, 342, 372, 402, 432, 462,
                        492, 522, 603, 609, 615, 621, 627));
    }

    private static void checkBoss(EnemyType type, int lastFrame, List<Integer> charge, List<Integer> turn,
                                  int returning, List<Integer> volleys) throws Exception {
        GameSimulation game = isolated(type);
        for (int frame = 1; frame <= lastFrame; frame++) {
            if (type == EnemyType.BOSS1B && frame == 524) {
                Field hp = GameSimulation.Enemy.class.getDeclaredField("hp");
                hp.setAccessible(true);
                hp.setDouble(game.enemies().get(0), 1250);
            }
            game.tick(Input.NONE);
            String label = type + " frame " + frame;
            assertEquals(label, charge.contains(frame) ? 1 : 0, cues(game, Event.BOSS1_CHARGE));
            assertEquals(label, turn.contains(frame) ? 1 : 0, cues(game, Event.BOSS1_TURN));
            assertEquals(label, frame == returning ? 1 : 0, cues(game, Event.BOSS1_RETURN));
            assertEquals(label, volleys.contains(frame) ? 1 : 0, cues(game, Event.ENEMY_VOLLEY));
            if (frame == 31) {
                assertEquals(4, game.projectiles().size());
                assertEquals(1, cues(game, Event.ENEMY_FIRE));
            }
        }
    }

    @Test public void healthySecondBossRepeatsItsFirstTurnInsteadOfTheFinalVolley() throws Exception {
        GameSimulation game = isolated(EnemyType.BOSS1B);
        GameSimulation.Enemy boss = game.enemies().get(0);
        for (int i = 0; i < 524; i++) game.tick(Input.NONE);
        assertEquals(61, boss.frame());
        game.tick(Input.NONE);
        assertEquals(1, cues(game, Event.BOSS1_TURN));
        for (int i = 0; i < 20; i++) game.tick(Input.NONE);
        assertEquals(1, cues(game, Event.BOSS1_CHARGE));
    }

    @Test public void onlyTheSecondBomberPlaysEneshotForItsPairs() throws Exception {
        for (EnemyType type : List.of(EnemyType.BOMBER, EnemyType.BOMBER2)) {
            GameSimulation game = isolated(type);
            List<Integer> volleys = new ArrayList<>();
            for (int frame = 1; frame <= 250; frame++) {
                game.tick(Input.NONE);
                if (frame == 46) assertEquals(2, game.projectiles().size());
                for (int i = 0; i < cues(game, Event.ENEMY_VOLLEY); i++) volleys.add(frame);
            }
            assertEquals(type == EnemyType.BOMBER ? List.of() : List.of(46, 48, 50, 52, 54, 241, 244, 247, 250), volleys);
        }
    }

    @Test public void plasmaRestartKeepsTheLockFlashButDoesNotOverlapEitherSound() throws Exception {
        GameSimulation game = armed(Primary.PLASMA, 1);
        game.tick(FIRE);
        assertEquals(1, cues(game, Event.PLASMA_ACTIVE));
        assertEquals(0, cues(game, Event.PLASMA_HIT_SOUND));
        var target = spawn(game, EnemyType.BOSS1A);
        ((GameSimulation.Enemy[]) field("plasmaTargets").get(game))[0] = target;
        for (int elapsed = 1; elapsed <= 5; elapsed++) {
            // Force a fresh controller pulse every tick to exercise both independent overlap guards.
            field("plasmaTicks").setInt(game, 0);
            game.tick(FIRE);
            assertEquals(1, cues(game, Event.PLASMA_LOCK));
            assertEquals(elapsed == 4 ? 1 : 0, cues(game, Event.PLASMA_ACTIVE));
            assertEquals(elapsed == 1 || elapsed == 5 ? 1 : 0, cues(game, Event.PLASMA_HIT_SOUND));
        }
    }

    private static int cues(GameSimulation game, Event cue) {
        return (int) game.eventPositions().stream().filter(position -> position.event() == cue).count();
    }

    private static GameSimulation armed(Primary weapon, int level) {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(NORMAL, 2, 0, 3, 15, 1, 0, 0,
                new WeaponInventory.Snapshot(weapon, level, WeaponInventory.Secondary.NONE, 0));
        return game;
    }

    private static GameSimulation isolated(EnemyType type) throws Exception {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(NORMAL, type == EnemyType.BOMBER2 ? 7 : 1, 0, 3, 15);
        field("timelineHeld").setBoolean(game, true);
        field("invulnerableTicks").setInt(game, 1000);
        spawn(game, type);
        return game;
    }

    private static GameSimulation.Enemy spawn(GameSimulation game, EnemyType type) throws Exception {
        var spawn = GameSimulation.class.getDeclaredMethod("spawnEnemy", EnemyType.class, double.class, double.class);
        spawn.setAccessible(true);
        return (GameSimulation.Enemy) spawn.invoke(game, type, 150, 100);
    }

    private static Field field(String name) throws Exception {
        Field field = GameSimulation.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
