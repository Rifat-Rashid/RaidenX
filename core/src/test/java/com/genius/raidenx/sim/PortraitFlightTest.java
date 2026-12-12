package com.genius.raidenx.sim;

import static com.genius.raidenx.sim.GameSimulation.Difficulty.NORMAL;
import static com.genius.raidenx.sim.GameSimulation.Input.NONE;
import static org.junit.Assert.*;

import com.genius.raidenx.sim.GameSimulation.Input;
import org.junit.Test;

public final class PortraitFlightTest {
    private static final Input UP = new Input(true, false, false, false, false, false);
    private static final Input DOWN = new Input(false, true, false, false, false, false);
    private static final Input FIRE = new Input(false, false, false, false, true, false);

    private static GameSimulation fly(Input direction, boolean portrait) {
        GameSimulation game = new GameSimulation(42);
        if (portrait) game.setPortraitFlightBounds(-120, 540);
        game.startFromCheckpoint(NORMAL, 2, 0, 3, 15);
        for (int i = 0; i < 74; i++) {
            double previous = game.shipY();
            game.tick(direction);
            if (game.shipY() == previous) break;
        }
        assertTrue(game.shipVisible());
        return game;
    }

    @Test public void onlyPortraitExtendsFlightAndKeepsTheFullHullVisible() {
        assertEquals(48, fly(UP, false).shipY(), 0);
        assertEquals(340, fly(DOWN, false).shipY(), 0);
        GameSimulation top = fly(UP, true);
        GameSimulation bottom = fly(DOWN, true);
        assertEquals(-105, top.shipY(), 0);
        assertEquals(525, bottom.shipY(), 0);
        top.setPortraitFlightBounds(-70, 480);
        bottom.setPortraitFlightBounds(-70, 480);
        assertEquals(-55, top.shipY(), 0);
        assertEquals(465, bottom.shipY(), 0);
    }

    @Test public void enemyRoundsCrossBothOldBordersAndHitAtTheActualShipPosition() {
        for (Input direction : new Input[]{UP, DOWN}) {
            GameSimulation game = fly(direction, true);
            boolean top = direction == UP;
            double y = top ? 5 : 345;
            if (top) game.shootEnemy(game.shipX(), y, 0, 220, 1);
            else game.spawnEnemyShotCast(new EnemyShotCast.Launch(EnemyShotCast.STANDARD,
                    game.shipX(), y, 180));
            for (int i = 0; i < 50 && game.shipVisible(); i++) game.tick(NONE);
            assertTrue(game.events().contains(GameSimulation.Event.SHIP_DESTROYED));
            assertEquals(top ? -105 : 525, game.shipY(), 0);
        }
    }

    @Test public void playerFireCrossesOriginalCeilingAndExpiresBeyondPortraitCeiling() {
        GameSimulation game = fly(UP, true);
        for (int i = 0; i < 20; i++) game.tick(DOWN);
        game.tick(FIRE);
        boolean crossed = false;
        for (int i = 0; i < 30; i++) {
            game.tick(NONE);
            for (GameSimulation.Projectile shot : game.projectiles()) {
                if (shot.type() == GameSimulation.ProjectileType.VULCAN && shot.y() < -60) crossed = true;
            }
        }
        assertTrue(crossed);
        assertFalse(game.projectiles().stream().anyMatch(p -> p.type() == GameSimulation.ProjectileType.VULCAN));
    }

    @Test public void bombStockCanBeCollectedInEitherExtension() {
        for (Input direction : new Input[]{UP, DOWN}) {
            GameSimulation game = fly(direction, true);
            game.spawnWeaponPickup(GameSimulation.PickupType.BOMB_STOCK, game.shipX(), game.shipY(), -1);
            game.tick(NONE);
            assertEquals(4, game.bombs());
        }
    }
}
