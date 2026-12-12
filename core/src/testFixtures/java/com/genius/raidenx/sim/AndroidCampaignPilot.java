package com.genius.raidenx.sim;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Campaign test pilot for key events delivered asynchronously to the render thread. */
public final class AndroidCampaignPilot {
    private static final int HORIZON = 22;
    private static final int MAX_DELAY = 12;
    private static final int MIN_X = 15;
    private static final int MAX_X = 285;
    private final double minY;
    private final double maxY;

    private final ArrayDeque<Command> pending = new ArrayDeque<>();
    private final Map<Integer, Position> enemyPositions = new HashMap<>();
    private final Map<GameSimulation.Pickup, Position> pickupPositions = new IdentityHashMap<>();
    private final List<Threat> threats = new ArrayList<>();
    private final int initialDelay;
    private double averageDelay;
    private double delayVariation = 1.5;
    private int lastTick = -1;
    private int lastStage;
    private int appliedX;
    private int appliedY;
    private int requestedX;
    private int requestedY;
    private int bombRequestTick = -1;
    private int bombRequestCount;
    private int bombReleaseUntil;
    private GameSimulation.Input previous = GameSimulation.Input.NONE;

    public AndroidCampaignPilot() {
        this(3);
    }

    public AndroidCampaignPilot(int initialDelayTicks) {
        this(initialDelayTicks, 48, 340);
    }

    public AndroidCampaignPilot(int initialDelayTicks, double minY, double maxY) {
        this.minY = minY;
        this.maxY = maxY;
        initialDelay = Math.max(0, Math.min(MAX_DELAY, initialDelayTicks));
        averageDelay = initialDelay;
    }

    public GameSimulation.Input input(GameSimulation game, GameSimulation.Input applied) {
        return input(game, applied, 2);
    }

    public GameSimulation.Input input(GameSimulation game, GameSimulation.Input applied, int decisionTicks) {
        if (decisionTicks < 1) throw new IllegalArgumentException("Decision spacing must be positive");
        int tick = game.stageTick();
        if (lastStage != game.stageNumber() || tick < lastTick) {
            pending.clear();
            enemyPositions.clear();
            pickupPositions.clear();
            averageDelay = initialDelay;
            delayVariation = 1.5;
            lastTick = -1;
            lastStage = game.stageNumber();
            requestedX = requestedY = appliedX = appliedY = 0;
            bombRequestTick = -1;
            bombReleaseUntil = 0;
        }
        if (tick == lastTick) return previous;
        readApplication(tick, axis(applied.left(), applied.right()), axis(applied.up(), applied.down()), decisionTicks);
        refreshThreats(game, Math.max(1, tick - lastTick));
        Position goal = chooseGoal(game);

        int centralDelay = (int) Math.round(averageDelay);
        int spread = Math.max(1, (int) Math.ceil(delayVariation));
        int earlyDelay = Math.max(0, centralDelay - spread);
        int lateDelay = Math.min(MAX_DELAY, centralDelay + spread);
        Maneuver best = new Maneuver(0, 0, Double.POSITIVE_INFINITY, HORIZON + 1);
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                Maneuver candidate = evaluate(game, goal, dx, dy, centralDelay, earlyDelay, lateDelay, decisionTicks);
                if (candidate.cost < best.cost) best = candidate;
            }
        }

        boolean bomb = chooseBomb(game, applied, best, lateDelay, decisionTicks);
        if (best.dx != requestedX || best.dy != requestedY) {
            pending.addLast(new Command(tick, best.dx, best.dy));
            requestedX = best.dx;
            requestedY = best.dy;
        }
        lastTick = tick;
        previous = new GameSimulation.Input(best.dy < 0, best.dy > 0, best.dx < 0, best.dx > 0, true, bomb);
        return previous;
    }

    private void readApplication(int tick, int dx, int dy, int decisionTicks) {
        while (!pending.isEmpty() && tick - pending.peekFirst().tick > MAX_DELAY + decisionTicks) pending.removeFirst();
        if (dx != appliedX || dy != appliedY) {
            Command acknowledged = null;
            for (Command command : pending) {
                if (command.dx == dx && command.dy == dy) {
                    acknowledged = command;
                    break;
                }
            }
            if (acknowledged != null) {
                while (pending.removeFirst() != acknowledged) {
                    // Samples between decisions can miss an input that has already been replaced.
                }
                double observed = clamp(tick - acknowledged.tick - (decisionTicks - 1) * 0.5, 0, MAX_DELAY);
                delayVariation += 0.2 * (Math.abs(observed - averageDelay) - delayVariation);
                averageDelay += 0.3 * (observed - averageDelay);
            }
            appliedX = dx;
            appliedY = dy;
        }
    }

    private void refreshThreats(GameSimulation game, int elapsed) {
        threats.clear();
        for (GameSimulation.Projectile shot : game.projectiles()) {
            if (shot.type() != GameSimulation.ProjectileType.ENEMY) continue;
            if (Math.abs(shot.x() - game.shipX()) > 165 || Math.abs(shot.y() - game.shipY()) > 165) continue;
            double halfExtent = EnemyShotBounds.spins(shot.symbolId()) ? 9 : 8;
            threats.add(new Threat(shot.x(), shot.y(), shot.velocityX(), shot.velocityY(), halfExtent, halfExtent));
        }
        Map<Integer, Position> current = new HashMap<>();
        for (GameSimulation.Enemy enemy : game.enemies()) {
            if (!enemy.visible()) continue;
            Position position = new Position(enemy.x(), enemy.y());
            Position last = enemyPositions.get(enemy.id());
            current.put(enemy.id(), position);
            WeaponPatterns.Bounds body = CombatHitboxes.body(enemy.type().symbolId(), enemy.frame());
            double radius = airRadius(enemy.type());
            if (body == null && radius == 0) continue;
            double vx = last == null ? 0 : clamp((position.x - last.x) / elapsed, -10, 10);
            double vy = last == null ? 0 : clamp((position.y - last.y) / elapsed, -10, 10);
            double x = position.x + (body == null ? 0 : body.centerX());
            double y = position.y + (body == null ? 0 : body.centerY());
            double halfX = body == null ? radius : body.halfWidth() + 2;
            double halfY = body == null ? radius : body.halfHeight() + 2;
            if (Math.abs(x - game.shipX()) <= 160 + halfX && Math.abs(y - game.shipY()) <= 160 + halfY) {
                threats.add(new Threat(x, y, vx, vy, halfX, halfY));
            }
        }
        enemyPositions.clear();
        enemyPositions.putAll(current);
    }

    private static double airRadius(GameSimulation.EnemyType type) {
        switch (type) {
            case CRYSTAL: case ASTEROID: case EMERALD: return 20;
            case FLY: case FLY2: case FLY3: case FLY4: case FLY5: case FV:
            case GLIDER: case KAMI: case VULTURE_LEFT: case VULTURE_RIGHT: return 12;
            default: return 0;
        }
    }

    private Position chooseGoal(GameSimulation game) {
        GameSimulation.Enemy boss = null;
        for (GameSimulation.Enemy enemy : game.enemies()) {
            if (enemy.visible() && enemy.type().name().startsWith("BOSS")
                    && enemy.type() != GameSimulation.EnemyType.BOSS4A) {
                boss = enemy;
                break;
            }
        }
        WeaponInventory.Snapshot stock = game.weaponSnapshot();
        double x = boss == null ? 150 : boss.x();
        double y = game.stageNumber() == 8 ? 288 : game.stageNumber() == 5 ? 320 : 312;
        // On tall screens the pilot can retreat below the old HUD during dense waves.
        if (maxY > 354 && game.stageNumber() != 5) y = game.stageNumber() == 8 ? 445 : 386;
        double bestPriority = boss == null ? 0.50 : 0.70;
        Map<GameSimulation.Pickup, Position> current = new IdentityHashMap<>();
        for (GameSimulation.Pickup pickup : game.pickups()) {
            if (!pickup.visible()) continue;
            Position previousPickup = pickupPositions.get(pickup);
            current.put(pickup, new Position(pickup.x(), pickup.y()));
            if (pickup.y() < 88 || pickup.y() > (maxY > 354 ? maxY - 15 : 354)) continue;
            double distance = Math.hypot(pickup.x() - game.shipX(), pickup.y() - game.shipY());
            double priority = pickupValue(pickup.type(), stock, game.bombs()) / (35 + distance);
            if (priority <= bestPriority) continue;
            bestPriority = priority;
            double lead = lastTick < 0 || previousPickup == null ? 0
                    : Math.min(6, averageDelay + 2) / Math.max(1, game.stageTick() - lastTick);
            x = pickup.x() + (previousPickup == null ? 0 : clamp((pickup.x() - previousPickup.x) * lead, -20, 20));
            y = pickup.y() + (previousPickup == null ? 0 : clamp((pickup.y() - previousPickup.y) * lead, -20, 20));
        }
        pickupPositions.clear();
        pickupPositions.putAll(current);
        return new Position(clamp(x, MIN_X, MAX_X), clamp(y, minY, maxY));
    }

    private static int pickupValue(GameSimulation.PickupType type, WeaponInventory.Snapshot weapons, int bombs) {
        switch (type) {
            case FAIRY: case EXTRA_CREDIT: return 170;
            case FULL_POWER: return weapons.primaryLevel() < 8 ? 152 : 0;
            case VULCAN: case LASER: case PLASMA:
                return weapons.primaryLevel() < 8 && type.name().equals(weapons.primary().name()) ? 113 : 0;
            case HOMING: case NUCLEAR:
                return weapons.secondaryLevel() < 4 && (weapons.secondaryLevel() == 0
                        || type.name().equals(weapons.secondary().name())) ? 82 : 0;
            case BOMB_STOCK: return bombs < 3 ? 105 : bombs < 6 ? 48 : 10;
            default: return 0;
        }
    }

    private Maneuver evaluate(GameSimulation game, Position goal, int dx, int dy, int delay,
                              int earlyDelay, int lateDelay, int decisionTicks) {
        Maneuver center = trajectory(game, goal, dx, dy, delay, decisionTicks);
        Maneuver early = trajectory(game, goal, dx, dy, earlyDelay, decisionTicks);
        Maneuver late = trajectory(game, goal, dx, dy, lateDelay, decisionTicks);
        double risk = (center.cost * 2 + early.cost + late.cost) / 4;
        double changes = (dx == requestedX ? 0 : 0.65) + (dy == requestedY ? 0 : 0.65);
        int collision = Math.min(center.collision, Math.min(early.collision, late.collision));
        return new Maneuver(dx, dy, risk + changes + (Math.abs(dx) + Math.abs(dy)) * 0.01, collision);
    }

    private Maneuver trajectory(GameSimulation game, Position goal, int dx, int dy, int delay, int decisionTicks) {
        double x = game.shipX();
        double y = game.shipY();
        double speed = game.difficulty().steering();
        int pathX = appliedX;
        int pathY = appliedY;
        int collision = HORIZON + 1;
        int stop = Math.min(HORIZON, delay + decisionTicks + 3);
        // Leave more clearance around dense late-stage waves when input delivery varies.
        double margin = game.stageNumber() >= 7 ? 23 : 15;
        double score = 0;
        for (int t = 1; t <= HORIZON; t++) {
            if (t <= delay) {
                for (Command command : pending) {
                    if (command.tick + delay < game.stageTick() + t) {
                        pathX = command.dx;
                        pathY = command.dy;
                    }
                }
            } else if (t <= stop) {
                pathX = dx;
                pathY = dy;
            } else {
                pathX = pathY = 0;
            }
            x = clamp(x + pathX * speed, MIN_X, MAX_X);
            y = clamp(y + pathY * speed, minY, maxY);
            if (t == stop) {
                score += Math.abs(x - goal.x) * 0.7 + Math.abs(y - goal.y) * 0.6;
                score += (Math.max(0, 28 - x) + Math.max(0, x - 272)) * 0.12;
            }
            // Keep planning during respawn protection so movement still leads out of danger when it expires.
            for (Threat threat : threats) {
                double gap = threat.gap(x, y, t);
                if (gap >= margin) continue;
                double penalty = margin - gap;
                score += penalty * penalty / (3 + t * 0.6);
                if (gap <= 0) {
                    collision = Math.min(collision, t);
                    score += 1500.0 / (4 + t);
                }
            }
        }
        return new Maneuver(dx, dy, score, collision);
    }

    private boolean chooseBomb(GameSimulation game, GameSimulation.Input applied, Maneuver best,
                               int delay, int decisionTicks) {
        int tick = game.stageTick();
        if (!game.controlsEnabled() || !game.shipVisible() || game.bombs() <= 0 || !game.activeBombs().isEmpty()) {
            bombRequestTick = -1;
            return false;
        }
        if (bombRequestTick >= 0) {
            if (bombRequestCount == game.bombsUsed() && tick - bombRequestTick <= MAX_DELAY + decisionTicks + 2) return true;
            bombRequestTick = -1;
            bombReleaseUntil = tick + delay + decisionTicks;
        }
        if (applied.bomb() || tick < bombReleaseUntil || game.shipInvulnerable()) return false;
        if (game.stageNumber() == 8) {
            // Queue the bomb before a predicted collision comes inside the delivery delay.
            if (best.collision > HORIZON) return false;
        } else if (best.collision > delay + decisionTicks + 7 || best.cost < 125) return false;
        bombRequestTick = tick;
        bombRequestCount = game.bombsUsed();
        return true;
    }

    private static int axis(boolean negative, boolean positive) {
        return (positive ? 1 : 0) - (negative ? 1 : 0);
    }

    private static double clamp(double value, double minimum, double maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private static final class Command {
        final int tick;
        final int dx;
        final int dy;

        Command(int tick, int dx, int dy) {
            this.tick = tick;
            this.dx = dx;
            this.dy = dy;
        }
    }

    private static final class Position {
        final double x;
        final double y;

        Position(double x, double y) {
            this.x = x;
            this.y = y;
        }
    }

    private static final class Threat {
        final double x;
        final double y;
        final double vx;
        final double vy;
        final double halfWidth;
        final double halfHeight;

        Threat(double x, double y, double vx, double vy, double halfWidth, double halfHeight) {
            this.x = x;
            this.y = y;
            this.vx = vx;
            this.vy = vy;
            this.halfWidth = halfWidth;
            this.halfHeight = halfHeight;
        }

        double gap(double shipX, double shipY, int tick) {
            return Math.max(Math.abs(shipX - x - vx * tick) - halfWidth, Math.abs(shipY - y - vy * tick) - halfHeight);
        }
    }

    private static final class Maneuver {
        final int dx;
        final int dy;
        final double cost;
        final int collision;

        Maneuver(int dx, int dy, double cost, int collision) {
            this.dx = dx;
            this.dy = dy;
            this.cost = cost;
            this.collision = collision;
        }
    }
}
