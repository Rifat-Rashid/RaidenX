package com.genius.raidenx.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.Test;

import static com.genius.raidenx.sim.GameSimulation.Difficulty.EASY;
import static com.genius.raidenx.sim.GameSimulation.Difficulty.HARD;
import static com.genius.raidenx.sim.GameSimulation.Difficulty.NORMAL;
import static com.genius.raidenx.sim.GameSimulation.Event.BOMB;
import static com.genius.raidenx.sim.GameSimulation.Event.FIRE;
import static com.genius.raidenx.sim.GameSimulation.Event.RESPAWN;
import static com.genius.raidenx.sim.GameSimulation.Event.SHIP_DESTROYED;
import static com.genius.raidenx.sim.GameSimulation.Input.NONE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public final class GameSimulationTest {
    private static final double TOLERANCE = 0.000001;

    @Test
    public void gunPickupTouchesTheCollectorAtItsCornerAndAwardsPointsOnTheNextTick() {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(NORMAL, 1, 0, 3, 15);
        advanceTo(game, 217, NONE);
        game.spawnWeaponPickup(GameSimulation.PickupType.VULCAN, game.shipX() + 13, game.shipY() + 13, -1);

        game.tick(NONE);
        assertEquals(1, game.itemsCollected());
        assertEquals(0, game.score());
        assertTrue(game.events().contains(GameSimulation.Event.PICKUP));
        int acquiredLevel = game.weaponSnapshot().primaryLevel();

        game.tick(NONE);
        assertEquals(1, game.itemsCollected());
        assertEquals(40 + acquiredLevel * 120, game.score());
        assertTrue(game.pickups().isEmpty());
    }

    @Test
    public void reproducesReferenceLaunchPositionsAndUnlock() {
        GameSimulation game = new GameSimulation(1);
        game.start(NORMAL);

        int[] ticks = {0, 88, 89, 108, 132, 133, 155, 156, 178, 179, 214, 216, 217};
        double[] y = {315, 315, 311, 235, 181, 181, 170, 170, 181, 181, 254, 256, 256};
        for (int index = 0; index < ticks.length; index++) {
            advanceTo(game, ticks[index], NONE);
            assertEquals(150, game.shipX(), TOLERANCE);
            assertEquals("Ship position at tick " + ticks[index], y[index], game.shipY(), TOLERANCE);
            assertEquals(ticks[index] * 0.85, game.scrollY(), TOLERANCE);
            assertEquals(ticks[index] < 217 ? GameSimulation.Phase.LAUNCHING : GameSimulation.Phase.PLAYING,
                    game.phase());
        }
    }

    @Test
    public void reproducesFirstSixWaveThresholds() {
        GameSimulation game = new GameSimulation(1);
        game.start(NORMAL);

        int[] spawnTicks = {361, 406, 437, 528, 679, 845};
        GameSimulation.EnemyType[] types = {
            GameSimulation.EnemyType.FLY, GameSimulation.EnemyType.FLY, GameSimulation.EnemyType.FLY,
            GameSimulation.EnemyType.SATELLITE1, GameSimulation.EnemyType.SATELLITE, GameSimulation.EnemyType.TANK
        };
        for (int index = 0; index < spawnTicks.length; index++) {
            advanceTo(game, spawnTicks[index] - 1, NONE);
            assertEquals(index + 2, game.stageFrame());
            game.tick(NONE);
            assertEquals(index + 3, game.stageFrame());
            assertEquals(types[index], game.enemies().get(game.enemies().size() - 1).type());
        }
        assertEquals(238, game.enemies().get(game.enemies().size() - 1).x(), TOLERANCE);
    }

    @Test
    public void preservesIndependentAxesAndSupportsFiringAndBombingAtOnce() {
        GameSimulation game = new GameSimulation(1);
        game.start(NORMAL);
        advanceTo(game, 220, NONE);
        GameSimulation.Input diagonalFire = new GameSimulation.Input(true, false, false, true, true, true);

        game.tick(diagonalFire);
        assertEquals(155, game.shipX(), TOLERANCE);
        assertEquals(251, game.shipY(), TOLERANCE);
        assertTrue(game.events().contains(FIRE));
        assertEquals(3, game.bombs());
        assertEquals(1, game.projectiles().size());

        game.tick(diagonalFire);
        assertTrue(game.events().contains(BOMB));
        assertEquals(2, game.bombs());
        assertEquals(235, game.projectiles().get(0).y(), TOLERANCE);
        assertTrue(game.bombTicks() > 0);

        advanceTo(game, 280, new GameSimulation.Input(true, false, false, true, true, false));
        assertEquals(285, game.shipX(), TOLERANCE);
        assertEquals(48, game.shipY(), TOLERANCE);
        assertTrue(game.projectiles().size() <= 3);
    }

    @Test
    public void decreasesSteeringSpeedOnHard() {
        GameSimulation game = new GameSimulation(1);
        game.start(HARD);
        advanceTo(game, 217, NONE);
        game.tick(new GameSimulation.Input(false, false, true, false, false, false));
        assertEquals(146, game.shipX(), TOLERANCE);
    }

    @Test
    public void firesTheAuthoredVulcanAndLaserVolleys() {
        GameSimulation game = new GameSimulation(1);
        GameSimulation.Input fire = new GameSimulation.Input(false, false, false, false, true, false);
        game.startFromCheckpoint(NORMAL, 2, 0, 3, 15, 1, 0, 0,
                new WeaponInventory.Snapshot(WeaponInventory.Primary.VULCAN, 8, WeaponInventory.Secondary.NONE, 0));
        game.tick(fire);
        assertTrue(game.projectiles().isEmpty());
        game.tick(fire);
        assertTrue(game.projectiles().isEmpty());
        game.tick(fire);
        assertEquals(5, game.projectiles().size());
        assertEquals(1388, game.projectiles().get(0).symbolId());
        assertEquals(-34.9998272071308, game.projectiles().get(3).rotation(), TOLERANCE);
        advanceTo(game, 6, fire);
        assertEquals(5, game.projectiles().size());
        game.tick(fire);
        assertEquals(10, game.projectiles().size());
        advanceTo(game, 11, fire);
        assertEquals(15, game.projectiles().size());

        game.startFromCheckpoint(NORMAL, 2, 0, 3, 15, 1, 0, 0,
                new WeaponInventory.Snapshot(WeaponInventory.Primary.LASER, 8, WeaponInventory.Secondary.NUCLEAR, 4));
        game.tick(fire);
        assertEquals(1, game.projectiles().size());
        assertEquals(1382, game.projectiles().get(0).symbolId());
        game.tick(fire);
        assertTrue(game.projectiles().stream().noneMatch(shot -> shot.type() == GameSimulation.ProjectileType.NUCLEAR));
        game.tick(NONE);
        var nuclear = game.projectiles().stream().filter(shot -> shot.type() == GameSimulation.ProjectileType.NUCLEAR)
                .findFirst().orElseThrow();
        assertEquals(1422, nuclear.symbolId());
        game.tick(NONE);
        assertEquals(248.9, nuclear.y(), TOLERANCE);
        advanceTo(game, 11, NONE);
        assertEquals(6, game.projectiles().stream().filter(shot -> shot.type() == GameSimulation.ProjectileType.LASER).count());
    }

    @Test
    public void launchesTheVulcanSlotAlreadySelectedWhenFireIsReleased() {
        GameSimulation game = new GameSimulation(1);
        GameSimulation.Input fire = new GameSimulation.Input(false, false, false, false, true, false);
        game.start(NORMAL);
        advanceTo(game, 219, NONE);

        game.tick(fire);
        assertEquals(1, game.projectiles().size());
        game.tick(fire);
        assertEquals(1, game.projectiles().size());
        game.tick(NONE);
        assertEquals(2, game.projectiles().size());
        assertEquals(1, game.projectiles().get(1).age());
        game.tick(NONE);
        assertEquals(240, game.projectiles().get(1).y(), TOLERANCE);
        advanceTo(game, 232, NONE);
        assertEquals(2, game.projectiles().size());
        game.tick(fire);
        assertEquals(3, game.projectiles().size());
    }

    @Test
    public void steersPlasmaAndStaggersTheMaxHomingBatches() {
        GameSimulation game = new GameSimulation(1);
        GameSimulation.Input turnAndFire = new GameSimulation.Input(false, false, false, true, true, false);
        game.startFromCheckpoint(NORMAL, 2, 0, 3, 15, 1, 0, 0,
                new WeaponInventory.Snapshot(WeaponInventory.Primary.PLASMA, 8, WeaponInventory.Secondary.HOMING, 4));
        game.tick(turnAndFire);
        assertEquals(4, game.projectiles().size());
        assertEquals(-90, game.projectiles().get(2).rotation(), TOLERANCE);
        assertEquals(8, game.plasmaLevel());
        assertEquals(1, game.plasmaArcs().size());
        assertEquals(game.shipX() + 45, game.plasmaArcs().get(0).x(1), TOLERANCE);
        advanceTo(game, 7, turnAndFire);
        assertEquals(8, game.projectiles().size());
        game.tick(NONE);
        assertTrue(game.plasmaArcs().isEmpty());
    }

    @Test
    public void earnsHomingMissilesFromTheOriginalRockyHarbourContainerWave() {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(EASY, 3, 0, 3, 15);
        for (int tick = 0; tick < 350 && game.weaponSnapshot().secondaryLevel() == 0; tick++) {
            double aimX = game.enemies().stream().filter(enemy -> enemy.type() == GameSimulation.EnemyType.CONTAINER)
                    .mapToDouble(GameSimulation.Enemy::x).findFirst().orElse(150);
            double aimY = 250;
            for (GameSimulation.Pickup pickup : game.pickups()) {
                if (pickup.type() == GameSimulation.PickupType.HOMING || pickup.type() == GameSimulation.PickupType.NUCLEAR) {
                    aimX = pickup.x();
                    aimY = pickup.y();
                    break;
                }
            }
            double dx = aimX - game.shipX();
            double dy = aimY - game.shipY();
            game.tick(new GameSimulation.Input(dy < -3, dy > 3, dx < -3, dx > 3, true, false));
        }
        assertEquals(272, game.stageTick());
        assertEquals(WeaponInventory.Secondary.HOMING, game.weaponSnapshot().secondary());
        assertEquals(1, game.weaponSnapshot().secondaryLevel());
        assertEquals(1, game.itemsCollected());
        assertEquals(610, game.score());
        assertEquals(15, game.credits());
    }

    @Test
    public void redBombShakesTheSourceStageFromFrameThreeThroughThirtyOne() {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(NORMAL, 1, 0, 3, 15);
        advanceTo(game, 219, NONE);
        game.tick(new GameSimulation.Input(false, false, false, false, false, true));
        game.tick(NONE);
        for (int frame = 2; frame < 92; frame++) {
            assertEquals(frame, game.activeBombs().get(0).frame());
            int offset = frame >= 3 && frame <= 31 ? (frame % 2 == 1 ? 2 : -2) : 0;
            assertEquals("red bomb frame " + frame, offset, game.redBombShakeX());
            assertEquals(150, game.shipX(), TOLERANCE);
            game.tick(NONE);
        }
        assertTrue(game.activeBombs().isEmpty());
        assertEquals(0, game.redBombShakeX());
    }

    @Test
    public void usesTheOriginalBlueAndPurpleBombOrigins() {
        GameSimulation game = new GameSimulation(1);
        GameSimulation.Input bomb = new GameSimulation.Input(false, false, false, false, false, true);
        GameSimulation.Input right = new GameSimulation.Input(false, false, false, true, false, false);
        game.startFromCheckpoint(NORMAL, 2, 0, 3, 15, 1, 0, 0,
                new WeaponInventory.Snapshot(WeaponInventory.Primary.LASER, 3, WeaponInventory.Secondary.NONE, 0));
        game.tick(bomb);
        game.tick(right);
        assertEquals(2, game.bombs());
        assertEquals(GameSimulation.BombType.BLUE, game.activeBombs().get(0).type());
        game.tick(NONE);
        assertEquals(0, game.redBombShakeX());
        assertEquals(game.shipX(), game.activeBombs().get(0).x(), TOLERANCE);
        game.tick(right);
        assertEquals(160, game.activeBombs().get(0).x(), TOLERANCE);

        game.startFromCheckpoint(NORMAL, 2, 0, 3, 15, 1, 0, 0,
                new WeaponInventory.Snapshot(WeaponInventory.Primary.PLASMA, 4, WeaponInventory.Secondary.NONE, 0));
        game.tick(bomb);
        game.tick(right);
        assertEquals(GameSimulation.BombType.PURPLE, game.activeBombs().get(0).type());
        game.tick(NONE);
        assertEquals(0, game.redBombShakeX());
        assertEquals(120, game.activeBombs().get(0).x(), TOLERANCE);
        assertEquals(175, game.activeBombs().get(0).y(), TOLERANCE);
    }

    @Test
    public void takesCreditOnRespawnAndSupportsStartingAgain() {
        GameSimulation game = new GameSimulation(1);
        game.start(NORMAL);
        assertEquals(1f, game.shipHullOpacity(), 0f);
        advanceTo(game, 217, NONE);
        assertEquals(1f, game.shipHullOpacity(), 0f);
        while (!game.events().contains(SHIP_DESTROYED) && game.stageTick() < 3000) game.tick(NONE);
        assertTrue(game.events().contains(SHIP_DESTROYED));
        assertFalse(game.shipVisible());
        assertEquals(3, game.bombs());
        assertEquals(15, game.credits());
        int deathTick = game.stageTick();
        game.tick(NONE);
        assertEquals(0, game.bombs());

        advanceTo(game, deathTick + 90, NONE);
        assertFalse(game.shipVisible());
        game.tick(NONE);
        assertTrue(game.events().contains(RESPAWN));
        assertEquals(14, game.credits());
        assertEquals(3, game.bombs());
        assertEquals(375, game.shipY(), TOLERANCE);
        assertEquals(1f, game.shipHullOpacity(), 0f);
        advanceTo(game, deathTick + 109, NONE);
        assertEquals(256, game.shipY(), TOLERANCE);
        assertTrue(game.shipInvulnerable());
        assertEquals(1f, game.shipHullOpacity(), 0f);

        int respawnTick = deathTick + 91;
        while (game.stageTick() < respawnTick + 87) {
            game.tick(NONE);
            assertEquals(1f, game.shipHullOpacity(), 0f);
        }
        game.tick(NONE);
        assertEquals(0.25f, game.shipHullOpacity(), 0f);
        game.tick(NONE);
        assertEquals(1f, game.shipHullOpacity(), 0f);
        game.tick(NONE);
        assertFalse(game.shipInvulnerable());
        assertEquals(1f, game.shipHullOpacity(), 0f);

        game.start(HARD);
        assertEquals(0, game.stageTick());
        assertEquals(0, game.score());
        assertEquals(15, game.credits());
        assertTrue(game.enemies().isEmpty());
        assertTrue(game.projectiles().isEmpty());
    }

    @Test
    public void aReusedSpinningShotStartsFreshAndGetsANewId() {
        GameSimulation game = new GameSimulation(1);
        game.start(NORMAL);
        advanceTo(game, 217, NONE);
        game.shootEnemy(150, -26, 0, 230, 1);
        GameSimulation.Projectile first = game.projectiles().get(0);
        int oldId = first.id();
        game.tick(NONE);
        game.tick(NONE);
        assertTrue(game.projectiles().isEmpty());
        game.shootEnemy(70, 12, 180, 220, 1);
        GameSimulation.Projectile second = game.projectiles().get(0);
        org.junit.Assert.assertSame(first, second);
        assertTrue(second.id() > oldId);
        assertEquals(0, second.age());
        assertEquals(220, second.symbolId());
        game.tick(NONE);
        game.tick(NONE);
        assertEquals(180, second.rotation(), 0);
        assertTrue(second.y() > 12);
    }

    @Test
    public void enemyShotClipsTheShipCornerAfterMovingAndHitsTheOriginalTopBorder() {
        GameSimulation game = new GameSimulation(1);
        game.start(NORMAL);
        advanceTo(game, 217, NONE);
        game.shootEnemy(150, -26, 0, 220, 1);
        game.shootEnemy(155.7, 265.5, 0, 220, 1);
        game.tick(NONE);
        assertEquals(2, game.projectiles().size());
        assertTrue(game.shipVisible());
        game.tick(NONE);
        assertTrue(game.events().contains(SHIP_DESTROYED));
        assertTrue(game.projectiles().isEmpty());
    }

    @Test
    public void centerVulcanHitsTheSourceSatelliteRectangleAndAwardsEachHit() throws Exception {
        int[] openingX = {83, 221, 247, 179, 136};
        Random opening = new Random(123) {
            private int index;

            @Override
            public int nextInt(int bound) {
                int value = super.nextInt(bound);
                return bound == 201 && index < openingX.length ? openingX[index++] - 50 : value;
            }
        };
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        GameSimulation game = constructor.newInstance(opening);
        game.start(NORMAL);
        advanceTo(game, 219, NONE);
        GameSimulation.Input fire = new GameSimulation.Input(false, false, false, false, true, false);
        while (!game.events().contains(GameSimulation.Event.VULCAN_HIT) && game.stageTick() < 600) game.tick(fire);
        assertEquals(539, game.stageTick());
        var firstHit = game.eventPositions().stream().filter(event -> event.event() == GameSimulation.Event.VULCAN_HIT)
                .findFirst().orElseThrow(AssertionError::new);
        var impactSlot = game.projectiles().stream()
                .filter(shot -> shot.type() == GameSimulation.ProjectileType.VULCAN
                        && shot.x() == firstHit.x() && shot.y() == firstHit.y())
                .findFirst().orElseThrow(AssertionError::new);
        assertEquals(10, game.score());
        game.tick(fire);
        assertFalse(game.projectiles().contains(impactSlot));
        var firstSatellite = game.enemies().stream()
                .filter(enemy -> enemy.type() == GameSimulation.EnemyType.SATELLITE1)
                .findFirst().orElseThrow(AssertionError::new);
        advanceTo(game, 572, fire);
        assertEquals(-1, firstSatellite.satelliteSmokeAge());
        game.tick(fire);
        assertEquals(0, firstSatellite.satelliteSmokeAge());
        advanceTo(game, 605, fire);
        assertEquals(200, game.score());
        assertFalse(game.events().contains(GameSimulation.Event.ENEMY_DESTROYED));
        assertTrue(game.enemies().contains(firstSatellite));
        game.tick(fire);
        assertTrue(game.events().contains(GameSimulation.Event.ENEMY_DESTROYED));
        assertEquals(179, game.eventPositions().stream()
                .filter(event -> event.event() == GameSimulation.Event.ENEMY_DESTROYED)
                .findFirst().orElseThrow(AssertionError::new).x(), TOLERANCE);
        assertEquals(20 * 10 + 1280, game.score());
        advanceTo(game, 763, fire);
        assertEquals(1680, game.score());
        assertFalse(game.events().contains(GameSimulation.Event.ENEMY_DESTROYED));
        game.tick(fire);
        assertTrue(game.events().contains(GameSimulation.Event.ENEMY_DESTROYED));
        assertEquals(2960, game.score());
    }

    @Test
    public void shipExplosionRollsForActiveEnemyCallbacksAndDefersTheirAwards() throws Exception {
        int[] openingX = {83, 221, 247, 179, 136};
        var opening = new Random(123) {
            int position;
            boolean hit;
            final List<Integer> blastRolls = new ArrayList<>();

            @Override
            public int nextInt(int bound) {
                int value = super.nextInt(bound);
                if (bound == 201 && position < openingX.length) return openingX[position++] - 50;
                if (bound == 8 || bound == 16) {
                    blastRolls.add(bound);
                    return hit ? (bound == 8 ? 0 : 1) : bound - 1;
                }
                return value;
            }
        };
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        GameSimulation game = constructor.newInstance(opening);
        game.start(NORMAL);
        advanceTo(game, 219, NONE);
        GameSimulation.Input fire = new GameSimulation.Input(false, false, false, false, true, false);
        advanceTo(game, 924, fire);
        assertTrue(game.shipVisible());
        game.tick(fire);
        assertTrue(game.events().contains(SHIP_DESTROYED));
        assertEquals(3, game.bombs());
        game.tick(fire);
        assertEquals(0, game.bombs());
        advanceTo(game, 935, fire);
        assertFalse(game.shipVisible());
        assertEquals(2960, game.score());
        assertTrue(opening.blastRolls.isEmpty());

        game.tick(NONE);
        assertEquals(List.of(16, 8, 8), opening.blastRolls);
        assertEquals(2960, game.score());
        opening.blastRolls.clear();
        opening.hit = true;
        game.tick(NONE);
        assertEquals(List.of(16, 8, 8), opening.blastRolls);
        assertEquals(2980, game.score());
        assertFalse(game.events().contains(GameSimulation.Event.ENEMY_DESTROYED));
        assertTrue(game.enemies().stream().anyMatch(enemy -> enemy.type() == GameSimulation.EnemyType.BOX));

        game.tick(NONE);
        assertEquals(3300, game.score());
        assertTrue(game.events().contains(GameSimulation.Event.ENEMY_DESTROYED));
        assertTrue(game.pickups().stream().anyMatch(pickup -> pickup.type() == GameSimulation.PickupType.MEDAL
                || pickup.type() == GameSimulation.PickupType.RARE_MEDAL
                || pickup.type() == GameSimulation.PickupType.BONUS_MEDAL));
        game.tick(NONE);
        assertEquals(3320, game.score());
        assertFalse(game.events().contains(GameSimulation.Event.ENEMY_DESTROYED));
        game.tick(NONE);
        assertEquals(3800, game.score());

        opening.hit = false;
        advanceTo(game, 1014, NONE);
        opening.blastRolls.clear();
        game.tick(NONE);
        assertFalse(opening.blastRolls.isEmpty());
        opening.blastRolls.clear();
        game.tick(NONE);
        assertEquals(14, game.credits());
        assertTrue(opening.blastRolls.isEmpty());

        opening.setSeed(123);
        opening.position = 0;
        game.startFromCheckpoint(NORMAL, 1, 0, 3, 0);
        advanceTo(game, 219, NONE);
        advanceTo(game, 1015, fire);
        opening.blastRolls.clear();
        game.tick(NONE);
        assertEquals(GameSimulation.Phase.GAME_OVER, game.phase());
        game.tick(NONE);
        assertTrue(opening.blastRolls.isEmpty());
    }

    @Test
    public void fairyStockPlaysBothClipsAndDropsFiveItemsOnTheObservedTicks() {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(NORMAL, 1, 0, 3, 15, 1, 0, 0,
                new WeaponInventory.Snapshot(WeaponInventory.Primary.VULCAN, 1, WeaponInventory.Secondary.NONE, 0, 2));
        while (!game.events().contains(SHIP_DESTROYED) && game.stageTick() < 3000) game.tick(NONE);
        assertTrue(game.events().contains(SHIP_DESTROYED));
        int death = game.stageTick();
        assertEquals(game.shipX(), game.fairyDepartureX(), TOLERANCE);
        assertEquals(game.shipY(), game.fairyDepartureY(), TOLERANCE);
        assertEquals(1, game.fairyDepartureFrame());
        assertTrue(game.pickups().isEmpty());

        game.tick(NONE);
        assertEquals(2, game.fairyDepartureFrame());
        assertEquals(1, game.pickups().size());
        assertEquals(2, game.weaponSnapshot().fairies());
        game.tick(NONE);
        assertEquals(1, game.weaponSnapshot().fairies());
        advanceTo(game, death + 71, NONE);
        assertEquals(72, game.fairyDepartureFrame());
        assertEquals(1, game.fairyReturnFrame());
        game.tick(NONE);
        assertEquals(0, game.fairyDepartureFrame());
        assertEquals(2, game.fairyReturnFrame());
        double[] sourceY = {111.3, 108.7, 104.25, 97.85, 89.5};
        for (int i = 0; i < sourceY.length; i++) {
            advanceTo(game, death + 121 + 6 * i, NONE);
            assertEquals(51 + 6 * i, game.fairyReturnFrame());
            assertFalse(game.pickups().stream().anyMatch(pickup -> pickup.age() == 1));
            game.tick(NONE);
            GameSimulation.Pickup drop = game.pickups().stream().filter(pickup -> pickup.age() == 1)
                    .findFirst().orElseThrow(AssertionError::new);
            boolean missile = drop.type() == GameSimulation.PickupType.NUCLEAR || drop.type() == GameSimulation.PickupType.HOMING;
            assertEquals((i & 1) == 1, missile);
            assertEquals(150, drop.x(), 3);
            assertEquals(sourceY[i], drop.y(), 6.01);
        }
        advanceTo(game, death + 165, NONE);
        assertEquals(95, game.fairyReturnFrame());
        game.tick(NONE);
        assertEquals(0, game.fairyReturnFrame());
        assertEquals(1, game.weaponSnapshot().fairies());
    }

    @Test
    public void fairyContactMatchesTheOriginalApproachAndAwardsScoreOnTheFollowingFrame() {
        GameSimulation game = new GameSimulation(1);
        game.start(NORMAL);
        advanceTo(game, 217, NONE);
        game.spawnWeaponPickup(GameSimulation.PickupType.FAIRY, 184, 321, -1);
        GameSimulation.Pickup fairy = game.pickups().get(0);
        assertEquals(256, game.shipY(), TOLERANCE);
        advanceTo(game, 232, NONE);
        assertEquals(184, fairy.x(), TOLERANCE);
        assertEquals(237.95, fairy.y(), TOLERANCE);
        game.tick(NONE);
        assertEquals(182.2, fairy.x(), TOLERANCE);
        assertEquals(238.85, fairy.y(), TOLERANCE);
        advanceTo(game, 245, NONE);
        assertEquals(160.2, fairy.x(), TOLERANCE);
        assertEquals(250.25, fairy.y(), TOLERANCE);
        assertEquals(0, game.weaponSnapshot().fairies());
        game.tick(NONE);
        assertTrue(game.pickups().isEmpty());
        assertEquals(1, game.weaponSnapshot().fairies());
        assertEquals(1, game.itemsCollected());
        assertEquals(0, game.score());
        GameSimulation.PickupAward award = game.pickupAwards().get(0);
        assertEquals(GameSimulation.PickupAward.Type.FAIRY, award.type());
        assertEquals(160.2, award.x(), TOLERANCE);
        assertEquals(250.25, award.y(), TOLERANCE);

        game.tick(NONE);
        assertEquals(10_000, game.score());
        assertEquals(2, award.frame());
        assertEquals(GameSimulation.PickupType.FAIRY, game.eventPositions().get(0).pickup());
        advanceTo(game, 294, NONE);
        assertTrue(game.pickupAwards().isEmpty());
    }

    @Test
    public void showsMaxedPrizesAndKeepsTheFirstMissileOnlyFullPowerContactSilent() {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(NORMAL, 2, 0, 3, 15, 1, 0, 0,
                new WeaponInventory.Snapshot(WeaponInventory.Primary.VULCAN, 8, WeaponInventory.Secondary.NUCLEAR, 4));
        game.spawnWeaponPickup(GameSimulation.PickupType.NUCLEAR, 150, 250, 0);
        game.tick(NONE);
        assertEquals(5_000, game.score());
        assertEquals(GameSimulation.PickupAward.Type.MAXED, game.pickupAwards().get(0).type());
        assertTrue(game.eventPositions().get(0).bonus());
        advanceTo(game, 48, NONE);
        assertTrue(game.pickupAwards().isEmpty());

        game.startFromCheckpoint(NORMAL, 2, 0, 3, 15, 1, 0, 0,
                new WeaponInventory.Snapshot(WeaponInventory.Primary.VULCAN, 8, WeaponInventory.Secondary.HOMING, 1));
        game.spawnWeaponPickup(GameSimulation.PickupType.FULL_POWER, 150, 250, -1);
        game.tick(NONE);
        assertEquals(500, game.score());
        assertEquals(4, game.weaponSnapshot().secondaryLevel());
        assertEquals(1, game.pickups().size());
        assertTrue(game.eventPositions().isEmpty());
        assertTrue(game.pickupAwards().isEmpty());
        game.tick(NONE);
        assertEquals(10_500, game.score());
        assertEquals(2, game.itemsCollected());
        assertTrue(game.pickups().isEmpty());
        assertEquals(GameSimulation.PickupAward.Type.FULL_POWER, game.pickupAwards().get(0).type());
        assertTrue(game.eventPositions().get(0).bonus());
    }

    @Test
    public void restoresBasaltCityCheckpointAndUsesItsOwnWaveClock() {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(NORMAL, 2, 28_270, 2, 12);

        assertEquals(2, game.stageNumber());
        assertEquals(28_270, game.score());
        assertEquals(2, game.bombs());
        assertEquals(12, game.credits());
        assertEquals(GameSimulation.Phase.PLAYING, game.phase());
        assertFalse(game.advanceStage());
        advanceTo(game, 39, NONE);
        assertEquals(2, game.stageFrame());
        advanceTo(game, 40, NONE);
        assertEquals(3, game.stageFrame());
        assertEquals(GameSimulation.EnemyType.SATELLITE, game.enemies().get(0).type());

        advanceTo(game, 239, NONE);
        assertEquals(3, game.stageFrame());
        advanceTo(game, 240, NONE);
        assertEquals(4, game.stageFrame());
        assertEquals(GameSimulation.EnemyType.VULTURE_LEFT, game.enemies().get(1).type());

        advanceTo(game, 260, NONE);
        assertEquals(5, game.stageFrame());

        GameSimulation movingRight = new GameSimulation(1);
        movingRight.startFromCheckpoint(NORMAL, 2, 0, 3, 15);
        advanceTo(movingRight, 149, NONE);
        advanceTo(movingRight, 176, new GameSimulation.Input(false, false, false, true, false, false));
        advanceTo(movingRight, 240, NONE);
        assertEquals(285, movingRight.shipX(), TOLERANCE);
        assertEquals(GameSimulation.EnemyType.VULTURE_RIGHT, movingRight.enemies().get(1).type());
    }

    @Test
    public void restoresRockyHarbourAndReplaysTheFirstFourPlacements() {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(NORMAL, 3, 28_270, 2, 12);
        assertEquals(3, game.stageNumber());
        assertEquals(250, game.shipY(), TOLERANCE);

        int[] thresholds = {136, 204, 295, 307};
        GameSimulation.EnemyType[] types = {
            GameSimulation.EnemyType.TANK4, GameSimulation.EnemyType.CONTAINER,
            GameSimulation.EnemyType.TRACTOR, GameSimulation.EnemyType.BOX
        };
        for (int index = 0; index < thresholds.length; index++) {
            advanceTo(game, thresholds[index] - 1, NONE);
            assertEquals(index + 2, game.stageFrame());
            game.tick(NONE);
            assertEquals(index + 3, game.stageFrame());
            assertEquals(types[index], game.enemies().get(game.enemies().size() - 1).type());
        }
        assertEquals(280, game.enemies().get(game.enemies().size() - 1).x(), TOLERANCE);
    }

    @Test
    public void restoresGoldenDesertAndUsesItsExactFractionalClock() {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(NORMAL, 4, 32_470, 3, 14);
        assertEquals(4, game.stageNumber());
        assertEquals(32_470, game.score());
        assertEquals(250, game.shipY(), TOLERANCE);
        assertTrue(GameSimulation.supportsStage(4));

        int[] thresholds = {80, 144, 176, 208};
        for (int index = 0; index < thresholds.length; index++) {
            advanceTo(game, thresholds[index] - 1, NONE);
            assertEquals(index + 2, game.stageFrame());
            game.tick(NONE);
            assertEquals(index + 3, game.stageFrame());
            assertEquals(GameSimulation.EnemyType.KAMI, game.enemies().get(game.enemies().size() - 1).type());
        }
    }

    @Test
    public void restoresNuclearFactoryAndUsesTheAuthoredWaveClock() {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(NORMAL, 5, 45_000, 2, 10);
        assertEquals(5, game.stageNumber());
        assertEquals(45_000, game.score());
        assertEquals(2, game.bombs());
        assertEquals(10, game.credits());
        assertEquals(250, game.shipY(), TOLERANCE);
        assertTrue(game.stageFiveBackdropVisible());
        assertFalse(game.stageFiveInteriorVisible());

        int[] thresholds = {73, 182, 200, 345};
        GameSimulation.EnemyType[] types = {
            GameSimulation.EnemyType.SATELLITE, GameSimulation.EnemyType.FLY4,
            GameSimulation.EnemyType.FLY4, GameSimulation.EnemyType.TANK4
        };
        for (int i = 0; i < thresholds.length; i++) {
            advanceTo(game, thresholds[i] - 1, NONE);
            assertEquals(i + 2, game.stageFrame());
            game.tick(NONE);
            assertEquals(i + 3, game.stageFrame());
            assertEquals(types[i], game.enemies().get(game.enemies().size() - 1).type());
        }
    }

    @Test
    public void asteroidBeltScrollsBeforeControlsUnlockAndSpawnsItsFirstWaves() {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(NORMAL, 6, 90_000, 3, 13);
        GameSimulation.Input allActions = new GameSimulation.Input(false, false, false, true, true, true);

        advanceTo(game, 30, allActions);
        assertFalse(game.controlsEnabled());
        assertEquals(25.5, game.scrollY(), TOLERANCE);
        assertEquals(150, game.shipX(), TOLERANCE);
        assertEquals(3, game.bombs());
        assertTrue(game.projectiles().isEmpty());

        game.tick(allActions);
        assertTrue(game.controlsEnabled());
        assertEquals(155, game.shipX(), TOLERANCE);
        assertTrue(game.events().contains(FIRE));

        int[] ticks = {145, 163, 362, 380};
        for (int i = 0; i < ticks.length; i++) {
            advanceTo(game, ticks[i] - 1, NONE);
            assertEquals(i + 2, game.stageFrame());
            game.tick(NONE);
            assertEquals(i + 3, game.stageFrame());
        }
        assertTrue(game.enemies().stream().anyMatch(enemy -> enemy.type() == GameSimulation.EnemyType.SPIRAL_RIGHT));
    }

    @Test
    public void clearsNuclearFactoryAndCarriesTheCampaignThroughTheTimedTakeoff() {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(EASY, 5, 1_000, 3, 15);
        while (game.phase() == GameSimulation.Phase.PLAYING && game.stageTick() < 15_000) {
            game.tick(CampaignPilot.input(game));
        }
        assertEquals(GameSimulation.Phase.STAGE_CLEAR, game.phase());
        assertEquals(204, game.stageFrame());
        assertTrue(game.stageFiveInteriorVisible());
        assertFalse(game.stageFiveBackdropVisible());
        int bombs = game.bombs();
        int credits = game.credits();
        int bombsUsed = game.bombsUsed();

        finishResults(game);
        assertTrue(game.advanceStage());
        assertEquals(GameSimulation.Phase.TAKEOFF, game.phase());
        assertEquals(5, game.stageNumber());
        assertEquals(2, game.takeoffFrame());
        assertEquals(250, game.shipY(), TOLERANCE);
        GameSimulation.Input ignored = new GameSimulation.Input(true, false, false, true, true, true);
        for (int i = 1; i <= 769; i++) game.tick(ignored);
        assertEquals(384, game.takeoffFrame());
        assertTrue(game.stageFiveInteriorVisible());
        assertEquals(150, game.shipX(), TOLERANCE);
        assertEquals(bombs, game.bombs());
        game.tick(ignored);
        assertEquals(385, game.takeoffFrame());
        assertFalse(game.stageFiveInteriorVisible());
        for (int i = 771; i <= 2974; i++) game.tick(ignored);
        assertEquals(1486, game.takeoffFrame());
        for (int i = 0; i < 59; i++) game.tick(ignored);
        assertEquals(GameSimulation.Phase.TAKEOFF, game.phase());
        int scoreOnDeparture = game.score();
        int bombsOnDeparture = game.bombs();
        double departureY = game.shipY();
        game.tick(ignored);
        assertEquals(6, game.stageNumber());
        assertEquals(0, game.stageTick());
        assertEquals(1, game.stageFrame());
        assertEquals(0, game.takeoffFrame());
        assertEquals(departureY, game.shipY(), TOLERANCE);
        assertFalse(game.controlsEnabled());
        assertFalse(game.scrolling());
        assertEquals(scoreOnDeparture, game.score());
        assertEquals(credits, game.credits());
        assertEquals(bombsOnDeparture, game.bombs());
        assertEquals(bombsUsed, game.bombsUsed());
        game.tick(ignored);
        assertEquals(2, game.stageFrame());
        assertEquals(250, game.shipY(), TOLERANCE);
        assertEquals(0.85, game.scrollY(), TOLERANCE);
        assertFalse(game.controlsEnabled());
    }

    @Test
    public void battleshipUsesItsAuthoredEmitterAndOpeningWaveThresholds() {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(NORMAL, 7, 120_000, 3, 11);
        assertEquals(7, game.stageNumber());
        assertTrue(game.controlsEnabled());
        advanceTo(game, 72, NONE);
        assertTrue(game.enemies().isEmpty());

        int[] thresholds = {73, 254, 543, 688};
        for (int i = 0; i < thresholds.length; i++) {
            advanceTo(game, thresholds[i] - 1, NONE);
            assertEquals(i + 2, game.stageFrame());
            game.tick(NONE);
            assertEquals(i + 3, game.stageFrame());
            if (i == 0) {
                advanceTo(game, 78, NONE);
                GameSimulation.Enemy asteroid = game.enemies().stream()
                        .filter(enemy -> enemy.type() == GameSimulation.EnemyType.ASTEROID)
                        .findFirst().orElseThrow();
                double width = asteroid.visualScale() * 40;
                assertEquals(width, Math.round(width / 12) * 12, TOLERANCE);
                assertEquals(width * 0.8, asteroid.visualHeightScale() * 29, TOLERANCE);
            } else if (i == 1) {
                assertEquals(2, game.enemies().stream()
                        .filter(enemy -> enemy.type() == GameSimulation.EnemyType.CENTRY2).count());
            }
        }
    }

    @Test
    public void clearsAllEightStagesWithPortableInputFromNewGame() {
        GameSimulation game = new GameSimulation(11);
        HqCampaignPilot hqPilot = new HqCampaignPilot();
        game.start(EASY);
        for (int stage = 1; stage <= 8; stage++) {
            for (int tick = 0; tick < 18_000; tick++) {
                if (game.phase() == GameSimulation.Phase.STAGE_CLEAR
                        || game.phase() == GameSimulation.Phase.GAME_OVER) break;
                game.tick(stage == 8 ? hqPilot.input(game) : CampaignPilot.input(game));
            }
            assertEquals("stage after " + stage + "th clear", stage, game.stageNumber());
            assertEquals("phase after stage " + stage, GameSimulation.Phase.STAGE_CLEAR, game.phase());
            finishResults(game);
            if (stage < 8) assertTrue(game.advanceStage());
        }
    }

    @Test
    public void clearsRaidenHqAndReplaysTheMissionWithCarriedProgress() {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(EASY, 8, 700, 3, 15, 2);
        assertEquals(2, game.stageFrame());
        assertEquals(2, game.missionNumber());
        assertFalse(game.hasNextStage());

        int[] thresholds = {73, 91, 100, 109};
        for (int i = 0; i < thresholds.length; i++) {
            advanceTo(game, thresholds[i] - 1, NONE);
            assertEquals(i + 2, game.stageFrame());
            game.tick(NONE);
            assertEquals(i + 3, game.stageFrame());
        }

        boolean outerBossSeen = false;
        boolean middleBossSeen = false;
        boolean coreSeen = false;
        boolean coreExitSeen = false;
        boolean extraCreditSeen = false;
        for (int tick = 0; tick < 12_000 && game.phase() == GameSimulation.Phase.PLAYING; tick++) {
            game.tick(CampaignPilot.input(game));
            for (GameSimulation.Enemy enemy : game.enemies()) {
                if (enemy.type() == GameSimulation.EnemyType.BOSS8) outerBossSeen = true;
                if (enemy.type() == GameSimulation.EnemyType.BOSS8B) {
                    assertTrue(outerBossSeen);
                    assertEquals(188, game.stageFrame());
                    middleBossSeen = true;
                }
                if (enemy.type() == GameSimulation.EnemyType.BOSS8C) {
                    assertTrue(middleBossSeen);
                    if (!coreSeen) assertEquals(188, game.stageFrame());
                    if (game.stageFrame() != 188) {
                        assertEquals(189, game.stageFrame());
                        assertTrue(enemy.hqDefeatAge() > 0);
                        assertEquals(2, enemy.frame());
                        coreExitSeen = true;
                    }
                    coreSeen = true;
                }
            }
            for (GameSimulation.Pickup pickup : game.pickups()) {
                if (pickup.type() == GameSimulation.PickupType.EXTRA_CREDIT) extraCreditSeen = true;
            }
        }
        assertTrue(coreSeen);
        assertTrue(coreExitSeen);
        assertTrue(extraCreditSeen);
        assertEquals(GameSimulation.Phase.STAGE_CLEAR, game.phase());
        assertEquals(191, game.stageFrame());
        assertFalse(game.continueCampaign());
        finishResults(game);
        int resultScore = game.score();
        int resultBombs = game.bombs();
        int resultCredits = game.credits();

        assertTrue(game.advanceStage());
        assertEquals(GameSimulation.Phase.ENDING, game.phase());
        assertEquals(1, game.endingFrame());
        assertFalse(game.continueCampaign());
        while (game.endingBonusFrame() < 174) game.tick(NONE);
        assertFalse(game.endingBonusAwarded());
        assertEquals(resultScore, game.score());
        game.tick(NONE);
        assertTrue(game.endingBonusAwarded());
        assertEquals(175, game.endingBonusFrame());
        assertEquals(resultScore + 2_000_000, game.score());
        assertEquals(1, game.events().stream().filter(event -> event == GameSimulation.Event.ENDING_BONUS).count());

        while (game.endingFrame() < 861) game.tick(NONE);
        assertEquals(0, game.endingGroundTick());
        assertEquals(312, game.shipY(), TOLERANCE);
        game.tick(NONE);
        assertEquals(1, game.endingGroundTick());
        assertEquals(311, game.shipY(), TOLERANCE);
        while (game.endingFrame() < 1344) game.tick(NONE);
        int groundTick = game.endingGroundTick();
        assertTrue(groundTick > 900);
        while (game.phaseTick() < 2893) game.tick(NONE);
        assertEquals(groundTick, game.endingGroundTick());
        assertFalse(game.endingContinueAvailable());
        game.tick(NONE);
        assertEquals(1428, game.endingFrame());
        assertTrue(game.endingContinueAvailable());
        assertTrue(game.shipY() >= 186 && game.shipY() <= 189);
        assertEquals(243, game.endingBonusFrame());
        game.tick(NONE);
        assertEquals(resultScore + 2_000_000, game.score());
        assertTrue(game.continueCampaign());
        assertEquals(3, game.missionNumber());
        assertEquals(1, game.stageNumber());
        assertEquals(GameSimulation.Phase.LAUNCHING, game.phase());
        assertEquals(resultScore + 2_000_000, game.score());
        assertEquals(resultBombs, game.bombs());
        assertEquals(resultCredits, game.credits());
        assertEquals(EASY, game.difficulty());
        assertFalse(game.continueCampaign());

        WeaponInventory.Snapshot savedWeapons = new WeaponInventory.Snapshot(WeaponInventory.Primary.LASER, 6,
                WeaponInventory.Secondary.HOMING, 3, 2);
        game.startFromCheckpoint(EASY, 9, resultScore, resultBombs, resultCredits, 2, 4, 13, savedWeapons);
        assertEquals(GameSimulation.Phase.ENDING, game.phase());
        assertEquals(1, game.endingFrame());
        assertEquals(0, game.endingBonusFrame());
        assertFalse(game.endingBonusAwarded());
        assertEquals(resultScore, game.score());
        assertEquals(4, game.bombsUsed());
        assertEquals(13, game.itemsCollected());
        for (int tick = 0; tick < 2894; tick++) game.tick(NONE);
        assertTrue(game.continueCampaign());
        WeaponInventory.Snapshot carried = game.weaponSnapshot();
        assertEquals(savedWeapons.primary(), carried.primary());
        assertEquals(savedWeapons.primaryLevel(), carried.primaryLevel());
        assertEquals(savedWeapons.secondary(), carried.secondary());
        assertEquals(savedWeapons.secondaryLevel(), carried.secondaryLevel());
        assertEquals(savedWeapons.fairies(), carried.fairies());
    }

    @Test
    public void keepsEnemyShotsActiveThroughTheTallyAndNextStage() throws ReflectiveOperationException {
        GameSimulation game = new GameSimulation(5);
        game.startFromCheckpoint(NORMAL, 2, 100, 3, 15);
        var terrain = GameSimulation.class.getDeclaredField("scrollY");
        terrain.setAccessible(true);
        terrain.setDouble(game, StageTwoTimeline.SCROLL_END);
        var clear = GameSimulation.class.getDeclaredMethod("clearStage");
        clear.setAccessible(true);
        clear.invoke(game);

        game.shootEnemy(150, 215, 180, 220, 1);
        GameSimulation.Input heldControls = new GameSimulation.Input(true, false, true, false, true, true);
        for (int i = 0; i < 20 && game.shipVisible(); i++) {
            game.tick(heldControls);
            assertFalse(game.events().contains(FIRE));
            assertFalse(game.events().contains(BOMB));
        }
        assertFalse("The existing shot should hit during the results reveal", game.shipVisible());
        assertEquals(15, game.credits());
        assertEquals(3, game.stageResultsBombs());
        assertEquals(3, game.bombs());
        game.tick(NONE);
        assertEquals(0, game.bombs());
        int frameAtLoss = game.stageResultsFrame();
        for (int i = 0; i < 90; i++) game.tick(NONE);
        assertEquals(14, game.credits());
        assertTrue(game.stageResultsFrame() > frameAtLoss);
        finishResults(game);
        assertEquals(3_100, game.score());

        game.shootEnemy(150, 215, 180, 220, 1);
        for (int i = 0; i < 20 && game.shipVisible(); i++) game.tick(NONE);
        assertFalse("An enemy shot should also hit after the menu opens", game.shipVisible());
        assertTrue(game.stageResultsReady());
        assertEquals(14, game.credits());

        game.shootEnemy(65, 125, 180, 220, 1);
        game.tick(NONE);
        GameSimulation.Projectile surviving = game.projectiles().get(0);
        game.tick(NONE);
        double y = surviving.y();
        assertTrue(y > 125);
        assertTrue(game.advanceStage());
        assertEquals(3, game.stageNumber());
        assertSame(surviving, game.projectiles().get(0));
        assertFalse(game.shipVisible());
        assertEquals(14, game.credits());
        game.tick(NONE);
        assertTrue(surviving.y() > y);
        for (int i = 0; i < 90 && game.credits() == 14; i++) game.tick(NONE);
        assertEquals(13, game.credits());
    }

    private static void finishResults(GameSimulation game) {
        assertFalse(game.advanceStage());
        for (int i = 0; i < 12_000 && !game.stageResultsReady(); i++) game.tick(NONE);
        assertTrue("stage " + game.stageNumber() + " results did not open", game.stageResultsReady());
        assertEquals(0, game.stageResultsPoints());
    }

    private static void advanceTo(GameSimulation game, int tick, GameSimulation.Input input) {
        while (game.stageTick() < tick) game.tick(input);
    }
}
