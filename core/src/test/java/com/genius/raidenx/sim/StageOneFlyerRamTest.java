package com.genius.raidenx.sim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Random;
import org.junit.Test;

public final class StageOneFlyerRamTest {
    private static final GameSimulation.Input LEFT = new GameSimulation.Input(false, false, true, false, false, false);
    private static final GameSimulation.Input UP = new GameSimulation.Input(true, false, false, false, false, false);
    private static final GameSimulation.Input FIRE = new GameSimulation.Input(false, false, false, false, true, false);
    private static final GameSimulation.Input UP_FIRE = new GameSimulation.Input(true, false, false, false, true, false);
    private static final GameSimulation.Input BOMB = new GameSimulation.Input(false, false, false, false, false, true);

    @Test
    public void flyerScoreIsAwardedWhenTheSeparateDeathFrameClosesShipControl() throws Exception {
        GameSimulation game = openingAtX75();
        until(game, 254, UP);
        until(game, 372, GameSimulation.Input.NONE);
        until(game, 378, UP);
        assertTrue(game.shipVisible());
        assertEquals(126, game.shipY(), 0.000001);

        game.tick(UP);
        assertPosition(game, GameSimulation.Event.SHIP_DESTROYED, 75, 121);
        assertEquals(0, game.score());
        assertEquals(3, game.bombs());
        assertTrue(game.enemies().stream().anyMatch(enemy -> enemy.type() == GameSimulation.EnemyType.FLY));
        assertFalse(game.events().contains(GameSimulation.Event.ENEMY_DESTROYED));

        game.tick(UP);
        assertPosition(game, GameSimulation.Event.SHIP_DEATH_CONTROL_CLOSED, 75, 116);
        assertPosition(game, GameSimulation.Event.ENEMY_DESTROYED, 83, 116.95);
        assertEquals(150, game.score());
        assertEquals(0, game.bombs());
        assertFlyerPose(game, 2, 122.6, -137.917092141832);

        game.tick(UP);
        assertEquals(116, game.shipY(), 0.000001);
        assertFalse(game.events().contains(GameSimulation.Event.SHIP_DEATH_CONTROL_CLOSED));
        assertFlyerPose(game, 3, 122.6, -134.917092141832);
        game.tick(GameSimulation.Input.NONE);
        assertFlyerPose(game, 4, 122.6, -130.917092141832);
    }

    @Test
    public void flyerDoesNotRamWhileTheScaledBodyIsStillAboveTheShip() throws Exception {
        GameSimulation game = openingAtX75();
        until(game, 260, UP);
        assertEquals(126, game.shipY(), 0.000001);
        until(game, 379, GameSimulation.Input.NONE);
        assertTrue(game.shipVisible());
        assertEquals(0, game.score());

        game.tick(GameSimulation.Input.NONE);
        assertPosition(game, GameSimulation.Event.SHIP_DESTROYED, 75, 126);
        assertEquals(0, game.score());
        game.tick(GameSimulation.Input.NONE);
        assertPosition(game, GameSimulation.Event.ENEMY_DESTROYED, 83, 122.6);
        assertEquals(150, game.score());
    }

    @Test
    public void normalProjectileDeathAlsoPollsOneLastMovementBeforeShutdown() throws Exception {
        GameSimulation game = opening();
        until(game, 219, GameSimulation.Input.NONE);
        until(game, 924, FIRE);
        assertTrue(game.shipVisible());

        game.tick(UP_FIRE);
        assertPosition(game, GameSimulation.Event.SHIP_DESTROYED, 150, 251);
        assertEquals(2960, game.score());
        assertEquals(3, game.bombs());

        game.tick(UP_FIRE);
        assertPosition(game, GameSimulation.Event.SHIP_DEATH_CONTROL_CLOSED, 150, 246);
        assertEquals(0, game.bombs());
        assertEquals(15, game.credits());
        game.tick(UP);
        assertEquals(246, game.shipY(), 0.000001);
    }

    @Test
    public void earlyVulcanShotWaitsForTheNewFlyerDetectorAndScoresOnTheFollowingTick() throws Exception {
        GameSimulation game = openingAt(232, 85);
        until(game, 364, FIRE);
        assertEquals(0, game.score());
        assertFalse(game.events().contains(GameSimulation.Event.VULCAN_HIT));

        game.tick(FIRE);
        assertPosition(game, GameSimulation.Event.VULCAN_HIT, 85, 20);
        assertEquals(0, game.score());
        assertTrue(game.flyerDefeats().isEmpty());

        game.tick(FIRE);
        assertPosition(game, GameSimulation.Event.ENEMY_DESTROYED, 83, 23.15);
        assertEquals(150, game.score());
        assertFlyerPose(game, 2, 30.75, 179.507886016042);
        game.tick(FIRE);
        assertFlyerPose(game, 3, 30.75, 179.507886016042);
        until(game, 369, GameSimulation.Input.NONE);
        assertFlyerPose(game, 5, 30.75, 179.507886016042);
        game.tick(GameSimulation.Input.NONE);
        assertTrue(game.flyerDefeats().isEmpty());
    }

    @Test
    public void newerVulcanShotCanHitAfterMovementOnTheSameTick() throws Exception {
        GameSimulation game = openingAt(232, 85);
        until(game, 364, GameSimulation.Input.NONE);
        until(game, 372, FIRE);
        assertFalse(game.events().contains(GameSimulation.Event.VULCAN_HIT));
        game.tick(FIRE);
        assertPosition(game, GameSimulation.Event.VULCAN_HIT, 85, 100);
        assertEquals(0, game.score());

        game.tick(FIRE);
        assertPosition(game, GameSimulation.Event.ENEMY_DESTROYED, 83, 80.1);
        assertEquals(150, game.score());
        assertFlyerPose(game, 2, 86.55, 179.348569520686);
    }

    @Test
    public void initialFlyerDetectorStillAcceptsABombAndDefersTheAward() throws Exception {
        GameSimulation game = openingAt(232, 85);
        until(game, 354, GameSimulation.Input.NONE);
        until(game, 362, BOMB);
        assertEquals(1, game.bombsUsed());
        assertEquals(0, game.score());
        assertTrue(game.flyerDefeats().isEmpty());

        game.tick(BOMB);
        assertPosition(game, GameSimulation.Event.ENEMY_DESTROYED, 83, -0.55);
        assertEquals(150, game.score());
        assertFlyerPose(game, 2, 7.5, 179.55334539963);
    }

    private static GameSimulation openingAtX75() throws Exception {
        return openingAt(234, 75);
    }

    private static GameSimulation openingAt(int tick, double x) throws Exception {
        GameSimulation game = opening();
        until(game, 219, GameSimulation.Input.NONE);
        until(game, tick, LEFT);
        assertEquals(x, game.shipX(), 0.000001);
        return game;
    }

    private static GameSimulation opening() throws Exception {
        Random random = new Random(123) {
            private final int[] sourcePositions = {83, 221, 247, 179, 136};
            private int index;

            @Override public int nextInt(int bound) {
                int draw = super.nextInt(bound);
                return bound == 201 && index < sourcePositions.length ? sourcePositions[index++] - 50 : draw;
            }
        };
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        GameSimulation game = constructor.newInstance(random);
        game.start(GameSimulation.Difficulty.NORMAL);
        return game;
    }

    private static void until(GameSimulation game, int tick, GameSimulation.Input input) {
        while (game.stageTick() < tick) game.tick(input);
    }

    private static void assertFlyerPose(GameSimulation game, int frame, double y, double rotation) {
        assertEquals(1, game.flyerDefeats().size());
        GameSimulation.FlyerDefeat defeat = game.flyerDefeats().get(0);
        assertEquals(GameSimulation.EnemyType.FLY.symbolId(), defeat.symbolId());
        assertEquals(frame, defeat.frame());
        assertEquals(83, defeat.x(), 0.000001);
        assertEquals(y, defeat.y(), 0.000001);
        assertEquals(rotation, defeat.rotation(), 0.000001);
    }

    private static void assertPosition(GameSimulation game, GameSimulation.Event event, double x, double y) {
        GameSimulation.EventPosition position = game.eventPositions().stream()
                .filter(candidate -> candidate.event() == event).findFirst()
                .orElseThrow(() -> new AssertionError(event + " missing at tick " + game.stageTick()));
        assertEquals(x, position.x(), 0.000001);
        assertEquals(y, position.y(), 0.000001);
    }
}
