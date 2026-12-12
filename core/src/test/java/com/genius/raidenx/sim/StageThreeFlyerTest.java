package com.genius.raidenx.sim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;
import org.junit.Test;

public final class StageThreeFlyerTest {
    private static final GameSimulation.Input FIRE = new GameSimulation.Input(false, false, false, false, true, false);
    private static final double POSE_TOLERANCE = 0.000001;

    @Test
    public void waveEightFlyerRejectsEarlyFireAndStillReadsTheAwardTickShot() throws Exception {
        GameSimulation game = rockyHarbour();
        until(game, 635, GameSimulation.Input.NONE);
        until(game, 647, FIRE);
        int startingScore = game.score();

        game.tick(FIRE);
        assertEquals(8, game.stageFrame());
        assertEquals(startingScore, game.score());
        assertFalse(game.events().contains(GameSimulation.Event.VULCAN_HIT));
        assertTrue(firstFlyerIsPresent(game));
        assertEquals(List.of(20.0, 60.0, 100.0), vulcanY(game));

        until(game, 650, FIRE);
        assertEquals(startingScore, game.score());
        assertEquals(List.of(GameSimulation.Event.VULCAN_HIT), contactEvents(game));
        assertEquals(20, event(game, GameSimulation.Event.VULCAN_HIT).y(), 0.000001);
        assertTrue(firstFlyerIsPresent(game));

        game.tick(FIRE);
        assertEquals(List.of(GameSimulation.Event.VULCAN_HIT, GameSimulation.Event.ENEMY_DESTROYED), contactEvents(game));
        assertEquals(40, event(game, GameSimulation.Event.VULCAN_HIT).y(), 0.000001);
        GameSimulation.EventPosition award = event(game, GameSimulation.Event.ENEMY_DESTROYED);
        assertEquals(GameSimulation.EnemyType.FLY3.symbolId(), award.symbolId());
        assertEquals(150, award.x(), 0.000001);
        assertEquals(44.1, award.y(), 0.000001);
        assertEquals(150, award.attachmentX(), 0.000001);
        assertEquals(34.35, award.attachmentY(), 0.000001);
        assertEquals(startingScore + 180, game.score());
        assertFalse(firstFlyerIsPresent(game));
        assertEquals(List.of(40.0, 260.0), vulcanY(game));

        game.tick(FIRE);
        assertFalse(game.events().contains(GameSimulation.Event.ENEMY_DESTROYED));
        assertEquals(startingScore + 180, game.score());
        assertEquals(List.of(240.0), vulcanY(game));
    }

    @Test
    public void bankingApproachPublishesTheOriginalDefeatHeading() throws Exception {
        replayFlyer("rocky-flyer-approach", false, -1);
    }

    @Test
    public void guidedDiveRamsAndFreezesTheLastMovedDefeatPose() throws Exception {
        replayFlyer("rocky-flyer-dive-ram", false, 743);
    }

    @Test
    public void guidedDiveDetachesAtTheRotatedHullBorderWithoutAwardingPoints() throws Exception {
        replayFlyer("rocky-flyer-dive-border", true, -1);
    }

    private static void replayFlyer(String reference, boolean protectShip, int ramTick) throws Exception {
        GameSimulation game = rockyHarbour();
        if (protectShip) {
            until(game, 600, GameSimulation.Input.NONE);
            var invulnerability = GameSimulation.class.getDeclaredField("invulnerableTicks");
            invulnerability.setAccessible(true);
            invulnerability.setInt(game, 200);
        }
        var poseFrame = GameSimulation.Enemy.class.getDeclaredField("positionFrame");
        poseFrame.setAccessible(true);
        var resource = StageThreeFlyerTest.class.getResourceAsStream("/raidenx/" + reference + ".csv");
        assertNotNull(reference, resource);
        int actorId = -1;
        int previousMask = 0;
        try (var rows = new BufferedReader(new InputStreamReader(resource, StandardCharsets.UTF_8))) {
            rows.readLine();
            for (String line = rows.readLine(); line != null; line = rows.readLine()) {
                String[] row = line.split(",", -1);
                int tick = Integer.parseInt(row[0]);
                String label = reference + " tick " + tick;
                until(game, tick - 1, GameSimulation.Input.NONE);
                int previousScore = game.score();
                // The observer publishes the held keys before their next ship movement callback.
                game.tick(new GameSimulation.Input((previousMask & 4) != 0, (previousMask & 8) != 0,
                        (previousMask & 1) != 0, (previousMask & 2) != 0,
                        (previousMask & 16) != 0, (previousMask & 32) != 0));
                previousMask = Integer.parseInt(row[1]);
                assertEquals(label, Double.parseDouble(row[2]), game.shipX(), POSE_TOLERANCE);
                assertEquals(label, Double.parseDouble(row[3]), game.shipY(), POSE_TOLERANCE);
                assertEquals(label, tick == ramTick, game.events().contains(GameSimulation.Event.SHIP_DESTROYED));
                if (actorId < 0 && row[5].equals("1")) {
                    actorId = game.enemies().stream().filter(enemy -> enemy.type() == GameSimulation.EnemyType.FLY3
                            && enemy.x() == 150).findFirst().orElseThrow().id();
                }
                int trackedId = actorId;
                GameSimulation.Enemy live = game.enemies().stream().filter(enemy -> enemy.id() == trackedId)
                        .findFirst().orElse(null);
                if (row[5].equals("1") && row[9].equals("0")) {
                    assertNotNull(label, live);
                    assertEquals(label, Integer.parseInt(row[4]), poseFrame.getInt(live));
                    assertPose(label, row, live.x(), live.y(), live.rotation());
                } else {
                    assertNull(label, live);
                    if (!row[5].isEmpty() && !row[5].equals("1")) {
                        assertEquals(label, 1, game.flyerDefeats().size());
                        GameSimulation.FlyerDefeat defeat = game.flyerDefeats().get(0);
                        assertEquals(label, GameSimulation.EnemyType.FLY3.symbolId(), defeat.symbolId());
                        assertEquals(label, Integer.parseInt(row[5]), defeat.frame());
                        assertPose(label, row, defeat.x(), defeat.y(), defeat.rotation());
                    } else {
                        assertTrue(label, game.flyerDefeats().isEmpty());
                    }
                }
                if (row[12].isEmpty()) {
                    assertFalse(label, game.eventPositions().stream().anyMatch(position ->
                            position.event() == GameSimulation.Event.ENEMY_DESTROYED
                                    && position.symbolId() == GameSimulation.EnemyType.FLY3.symbolId()));
                } else {
                    GameSimulation.EventPosition award = event(game, GameSimulation.Event.ENEMY_DESTROYED);
                    assertEquals(label, GameSimulation.EnemyType.FLY3.symbolId(), award.symbolId());
                    assertEquals(label, Double.parseDouble(row[10]), award.attachmentX(), POSE_TOLERANCE);
                    assertEquals(label, Double.parseDouble(row[11]), award.attachmentY(), POSE_TOLERANCE);
                    assertPose(label, row, award.x(), award.y(), award.turretRotation());
                    assertEquals(label, Integer.parseInt(row[12]), game.score() - previousScore);
                }
            }
        }
        assertTrue("The original flyer was replayed", actorId >= 0);
    }

    private static void assertPose(String label, String[] row, double x, double y, double rotation) {
        assertEquals(label, Double.parseDouble(row[6]), x, POSE_TOLERANCE);
        assertEquals(label, Double.parseDouble(row[7]), y, POSE_TOLERANCE);
        if (!row[8].isEmpty()) assertEquals(label, Double.parseDouble(row[8]), rotation, POSE_TOLERANCE);
    }

    private static GameSimulation rockyHarbour() throws Exception {
        Random random = new Random(123) {
            private final int[] sourcePositions = {150, 245};
            private int index;

            @Override public int nextInt(int bound) {
                int draw = super.nextInt(bound);
                return bound == 201 && index < sourcePositions.length ? sourcePositions[index++] - 50 : draw;
            }
        };
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        GameSimulation game = constructor.newInstance(random);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 3, 0, 3, 15);
        return game;
    }

    private static void until(GameSimulation game, int tick, GameSimulation.Input input) {
        while (game.stageTick() < tick) game.tick(input);
    }

    private static boolean firstFlyerIsPresent(GameSimulation game) {
        return game.enemies().stream().anyMatch(enemy -> enemy.type() == GameSimulation.EnemyType.FLY3 && enemy.x() == 150);
    }

    private static List<Double> vulcanY(GameSimulation game) {
        return game.projectiles().stream().filter(shot -> shot.type() == GameSimulation.ProjectileType.VULCAN)
                .map(GameSimulation.Projectile::y).sorted().collect(Collectors.toList());
    }

    private static List<GameSimulation.Event> contactEvents(GameSimulation game) {
        return game.eventPositions().stream().map(GameSimulation.EventPosition::event)
                .filter(event -> event == GameSimulation.Event.VULCAN_HIT || event == GameSimulation.Event.ENEMY_DESTROYED)
                .collect(Collectors.toList());
    }

    private static GameSimulation.EventPosition event(GameSimulation game, GameSimulation.Event type) {
        return game.eventPositions().stream().filter(position -> position.event() == type).findFirst()
                .orElseThrow(() -> new AssertionError(type + " missing at tick " + game.stageTick()));
    }
}
