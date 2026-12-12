package com.genius.raidenx.sim;

import java.util.HashMap;
import java.util.Map;

/** Test pilot for Raiden HQ using the same directional, firing and bomb inputs as the Android game. */
public final class HqCampaignPilot {
    private final Map<Integer, double[]> positions = new HashMap<>();
    private int previousTick = -1;

    public GameSimulation.Input input(GameSimulation game) {
        int bestX = 0, bestY = 0;
        double best = Double.NEGATIVE_INFINITY;
        double aimX = 150;
        for (GameSimulation.Enemy enemy : game.enemies()) {
            if (enemy.type() == GameSimulation.EnemyType.BOSS8
                    || enemy.type() == GameSimulation.EnemyType.BOSS8B
                    || enemy.type() == GameSimulation.EnemyType.BOSS8C) {
                aimX = enemy.x();
                break;
            }
        }
        int ticksElapsed = Math.max(1, game.stageTick() - previousTick);
        Map<Integer, double[]> velocities = new HashMap<>();
        for (GameSimulation.Enemy enemy : game.enemies()) {
            double[] previous = positions.get(enemy.id());
            if (previous != null) velocities.put(enemy.id(),
                    new double[]{(enemy.x() - previous[0]) / ticksElapsed, (enemy.y() - previous[1]) / ticksElapsed});
        }
        for (GameSimulation.Projectile shot : game.projectiles()) {
            if (shot.type() != GameSimulation.ProjectileType.ENEMY) continue;
            double[] previous = positions.get(shot.id());
            if (previous != null) velocities.put(shot.id(),
                    new double[]{(shot.x() - previous[0]) / ticksElapsed, (shot.y() - previous[1]) / ticksElapsed});
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                double x1 = clamp(game.shipX() + 5 * dx, 15, 285);
                double y1 = clamp(game.shipY() + 5 * dy, 16, 341);
                double score = -Math.abs(x1 - aimX) * 0.3 - Math.abs(y1 - 285) * 0.15
                        - (Math.abs(dx) + Math.abs(dy)) * 0.0005;
                for (GameSimulation.Enemy enemy : game.enemies()) {
                    double radius;
                    switch (enemy.type()) {
                        case FLY5: radius = 9; break;
                        case CRYSTAL: radius = 20; break;
                        case CENTRY: case SATELLITE: radius = 24; break;
                        default: continue;
                    }
                    double[] v = velocities.get(enemy.id());
                    double ex = v == null ? 0 : v[0];
                    double ey = v == null ? 0 : v[1];
                    score -= danger(game, dx, dy, enemy.x(), enemy.y(), ex, ey, radius, 20);
                }
                for (GameSimulation.Projectile shot : game.projectiles()) {
                    if (shot.type() != GameSimulation.ProjectileType.ENEMY) continue;
                    double[] v = velocities.get(shot.id());
                    double a = Math.toRadians(shot.rotation());
                    double ex = v == null ? Math.sin(a) * 4 : v[0];
                    double ey = v == null ? -Math.cos(a) * 4 : v[1];
                    score -= danger(game, dx, dy, shot.x(), shot.y(), ex, ey, 7, 30);
                }
                if (score > best) {
                    best = score;
                    bestX = dx;
                    bestY = dy;
                }
            }
        }
        previousTick = game.stageTick();
        positions.clear();
        for (GameSimulation.Enemy enemy : game.enemies()) positions.put(enemy.id(), new double[]{enemy.x(), enemy.y()});
        for (GameSimulation.Projectile shot : game.projectiles()) {
            if (shot.type() == GameSimulation.ProjectileType.ENEMY) positions.put(shot.id(), new double[]{shot.x(), shot.y()});
        }
        return new GameSimulation.Input(bestY < 0, bestY > 0, bestX < 0, bestX > 0, true, best < -500 && game.bombs() > 0);
    }

    private static double danger(GameSimulation game, int dx, int dy, double x, double y,
                          double vx, double vy, double radius, double weight) {
        double result = 0;
        for (int t = 1; t <= 12; t++) {
            double px = clamp(game.shipX() + 5 * dx * t, 15, 285);
            double py = clamp(game.shipY() + 5 * dy * t, 16, 341);
            double distance = Math.max(Math.abs(x + vx * t - px), Math.abs(y + vy * t - py));
            double penalty = Math.max(0, radius + 14 - distance);
            result += weight * penalty * penalty / (t * t + 2);
        }
        return result;
    }

    private static double clamp(double v, double min, double max) {
        return Math.min(max, Math.max(min, v));
    }
}
