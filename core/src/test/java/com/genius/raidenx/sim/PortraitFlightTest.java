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

    @Test public void stageOneKeepsBothEdgesThroughBothBossesAndTheirDefeats() throws Exception {
        GameSimulation game = new GameSimulation(42);
        game.setPortraitFlightBounds(-120, 540);
        game.start(NORMAL);
        var immunity = GameSimulation.class.getDeclaredField("invulnerableTicks");
        immunity.setAccessible(true);
        immunity.setInt(game, 12000);
        var damage = GameSimulation.class.getDeclaredMethod("applyContactDamage", GameSimulation.Enemy.class, double.class);
        damage.setAccessible(true);
        for (int i = 0; i < 300 && !game.controlsEnabled(); i++) game.tick(NONE);
        int defeats = 0;
        boolean descending = true;
        for (int tick = 0; tick < 10000 && game.controlsEnabled(); tick++) {
            double before = game.shipY();
            if (before == 525) descending = false;
            if (before == -105) descending = true;
            game.tick(descending ? DOWN : UP);
            if (!game.controlsEnabled()) break;
            double expected = descending ? Math.min(525, before + 5) : Math.max(-105, before - 5);
            assertEquals("Stage 1 wave " + game.stageFrame() + " tick " + tick, expected, game.shipY(), 0);
            if (game.shipY() == 525 && (game.stageFrame() == 102 || game.stageFrame() == 109)) {
                var type = defeats == 0 ? GameSimulation.EnemyType.BOSS1A : GameSimulation.EnemyType.BOSS1B;
                var boss = game.enemies().stream().filter(e -> e.type() == type).findFirst().orElseThrow();
                damage.invoke(game, boss, 10000.0);
                defeats++;
            }
        }
        assertEquals(2, defeats);
        assertEquals(GameSimulation.Phase.STAGE_CLEAR, game.phase());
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
