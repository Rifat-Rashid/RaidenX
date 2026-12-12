package com.genius.raidenx.sim;

/** Reads a live battle and chooses movement, fire and bomb inputs. */
public final class CampaignPilot {
    private CampaignPilot() {}

    public static GameSimulation.Input input(GameSimulation game) {
        return input(game, 1, false);
    }

    public static GameSimulation.Input input(GameSimulation game, int decisionTicks) {
        return input(game, decisionTicks, true);
    }

    private static GameSimulation.Input input(GameSimulation game, int decisionTicks, boolean collectPower) {
        GameSimulation.Enemy boss = game.enemies().stream()
                .filter(enemy -> enemy.type() == GameSimulation.EnemyType.BOSS1A
                        || enemy.type() == GameSimulation.EnemyType.BOSS1B
                        || enemy.type() == GameSimulation.EnemyType.BOSS2
                        || enemy.type() == GameSimulation.EnemyType.BOSS3
                        || enemy.type() == GameSimulation.EnemyType.BOSS4B
                        || enemy.type() == GameSimulation.EnemyType.BOSS5A
                        || enemy.type() == GameSimulation.EnemyType.BOSS5B
                        || enemy.type() == GameSimulation.EnemyType.BOSS5C
                        || enemy.type() == GameSimulation.EnemyType.BOSS6
                        || enemy.type() == GameSimulation.EnemyType.BOSS7
                        || enemy.type() == GameSimulation.EnemyType.BOSS8
                        || enemy.type() == GameSimulation.EnemyType.BOSS8B
                        || enemy.type() == GameSimulation.EnemyType.BOSS8C)
                .findFirst().orElse(null);
        GameSimulation.Pickup pickup = collectPower ? choosePickup(game, boss != null) : null;
        double aimX = pickup != null ? pickup.x() : boss == null ? 150 : boss.x();
        double aimY = pickup != null ? Math.max(48, Math.min(336, pickup.y() + 3)) : 314;
        double dangerRadius = collectPower ? 30 : 26;
        double enemyRadius = collectPower ? 60 : 52;
        int bestX = 0;
        int bestY = 0;
        double best = Double.NEGATIVE_INFINITY;
        double bestDanger = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                double x = Math.max(15, Math.min(285, game.shipX() + 5 * dx * decisionTicks));
                double y = Math.max(48, Math.min(340, game.shipY() + 5 * dy * decisionTicks));
                double value = -Math.abs(aimX - x) * 0.4 - Math.abs(aimY - y) * (pickup == null ? 0.3 : 0.45)
                        - (Math.abs(dx) + Math.abs(dy)) * 0.0005;
                double dangerCost = 0;
                for (GameSimulation.Projectile shot : game.projectiles()) {
                    if (shot.type() != GameSimulation.ProjectileType.ENEMY) continue;
                    for (int ahead = 1; ahead <= (collectPower ? 15 : 12); ahead++) {
                        int movementTicks = Math.min(ahead, collectPower ? decisionTicks + 1 : 5);
                        double futureX = Math.max(15, Math.min(285, game.shipX() + 5 * dx * movementTicks));
                        double futureY = Math.max(48, Math.min(340, game.shipY() + 5 * dy * movementTicks));
                        double danger = Math.hypot(futureX - shot.x() - ahead * shot.velocityX(),
                                futureY - shot.y() - ahead * shot.velocityY());
                        if (danger < dangerRadius) {
                            dangerCost += Math.pow(dangerRadius - danger, 2) * (collectPower ? 2 : 1)
                                    / (ahead * ahead + (collectPower ? 8 : 6));
                        }
                    }
                }
                for (GameSimulation.Enemy enemy : game.enemies()) {
                    if (enemy.type().name().contains("TANK") || enemy.type().name().contains("BOX")) continue;
                    double danger = Math.hypot(enemy.x() - x, enemy.y() - y);
                    if (danger < enemyRadius) dangerCost += Math.pow(enemyRadius - danger, 2);
                }
                value -= dangerCost;
                if (value > best) {
                    best = value;
                    bestX = dx;
                    bestY = dy;
                    bestDanger = dangerCost;
                }
            }
        }
        return new GameSimulation.Input(bestY < 0, bestY > 0, bestX < 0, bestX > 0, true,
                game.bombs() > 0 && (collectPower ? bestDanger > 20 : best < -90));
    }

    private static GameSimulation.Pickup choosePickup(GameSimulation game, boolean bossActive) {
        WeaponInventory.Snapshot stock = game.weaponSnapshot();
        GameSimulation.Pickup best = null;
        double bestPriority = bossActive ? 0.6 : 0.4;
        for (GameSimulation.Pickup pickup : game.pickups()) {
            if (!pickup.visible() || pickup.y() < 115 || pickup.y() > 353 || pickup.x() < 1 || pickup.x() > 299) continue;
            double distance = Math.hypot(pickup.x() - game.shipX(), pickup.y() - game.shipY());
            double priority = pickupValue(pickup.type(), stock, game.bombs()) / (36 + distance);
            if (priority > bestPriority) {
                bestPriority = priority;
                best = pickup;
            }
        }
        return best;
    }

    private static int pickupValue(GameSimulation.PickupType type, WeaponInventory.Snapshot stock, int bombs) {
        switch (type) {
            case FAIRY: case EXTRA_CREDIT: return 125;
            case FULL_POWER: return stock.primaryLevel() < 8 ? 110 : 0;
            case VULCAN: case LASER: case PLASMA:
                return stock.primaryLevel() < 8 && type.name().equals(stock.primary().name()) ? 78 : 0;
            case HOMING: case NUCLEAR:
                return stock.secondaryLevel() < 4 && (stock.secondaryLevel() == 0
                        || type.name().equals(stock.secondary().name())) ? 65 : 0;
            case BOMB_STOCK: return bombs < 6 ? 52 : 10;
            default: return 0;
        }
    }
}
