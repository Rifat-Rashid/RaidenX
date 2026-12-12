package com.genius.raidenx.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static com.genius.raidenx.sim.EnemyShotCast.LARGE;
import static com.genius.raidenx.sim.EnemyShotCast.SPINNING;
import static com.genius.raidenx.sim.EnemyShotCast.STANDARD;

/** The hull, gun actions, and health callback of the original battleship sprite 960. */
final class DreadBattleshipBoss {
    static final double STAGE_Y_SCALE = CombatHitboxes.BOSS7_STAGE_Y_SCALE;
    static final int APPROACH_END = 144;
    static final int SHELL_END_AGE = 17;
    static final int REMOVAL_AGE = 41;

    final List<EnemyShotCast.Launch> casts = new ArrayList<>(12);
    double cachedX;
    double cachedY;
    double aimLeft = Double.NaN;
    double aimRight = Double.NaN;
    double sweepAngle = Double.NaN;
    double rightSweepAngle = Double.NaN;
    double rotation = Double.NaN;
    double fallenDetectorX;
    double fallenDetectorY;
    int healthFrame = 2;
    int damageAge = -1;
    int hitTicks;
    int approachDraw = -1;
    int spawnTick;
    int defeatAge;
    int deploymentAge = -1;
    int shotCues;
    boolean hullDeployed;

    void approachLottery(double shipX, double shipY, Random random) {
        approachDraw = random.nextInt(9);
        if (approachDraw == 1) aim(shipX, shipY, true, true);
    }

    void trackShip(double shipX, double shipY) {
        rotation = bearing(cachedX, cachedY, shipX, shipY);
    }

    void trackWithoutCachedPosition(double shipX, double shipY) {
        // The source detector coerces absent xp and yp to zero in this SWF revision.
        rotation = bearing(0, 0, shipX, shipY);
    }

    private static double bearing(double x, double y, double shipX, double shipY) {
        double dy = shipY - y;
        return Math.toDegrees(Math.atan((x - shipX) / dy)) + (dy < 0 ? 0 : 180);
    }

    boolean updateHealth(double hp, double halfHealth) {
        if (hitTicks > 0) hitTicks--;
        if (healthFrame == 2 && hp <= halfHealth) {
            healthFrame = 4;
            damageAge = 0;
        } else if (damageAge >= 0) {
            damageAge++;
        }
        return hp <= 0;
    }

    void beginDefeat() {
        defeatAge = 1;
        healthFrame = 7;
        hitTicks = 0;
    }

    int detectorParentFrame() {
        if (!detectorActive()) return 0;
        return hitTicks == 0 ? 1 : 4 - hitTicks;
    }

    boolean detectorActive() { return defeatAge < SHELL_END_AGE; }

    int sourceFrame(int frame, double originY) {
        if (frame == 2) return originY < APPROACH_END ? 2 : 4;
        if (frame == 361) return 122;
        return frame + 1;
    }

    void attack(int previousFrame, int frame, boolean scrolling, double shipX, double shipY) {
        if (frame == 4 && previousFrame == 2) {
            hullDeployed = true;
            deploymentAge = 0;
        } else if (deploymentAge >= 0) {
            deploymentAge++;
        }
        double muzzleY = cachedY + 7;
        if (cycle(frame, 16, 286, 90)) {
            aim(shipX, shipY, true, true);
        } else if (frame == 2 && approachDraw == 1 && scrolling
                || cycle(frame, 17, 287, 90) || cycle(frame, 20, 290, 90)) {
            cast(STANDARD, cachedX - 35, muzzleY, aimLeft - 15);
            cast(STANDARD, cachedX - 35, muzzleY, aimLeft + 15);
            cast(STANDARD, cachedX + 35, muzzleY, aimRight - 15);
            cast(STANDARD, cachedX + 35, muzzleY, aimRight + 15);
        } else if (cycle(frame, 26, 296, 90)) {
            cast(STANDARD, cachedX - 35, muzzleY, aimLeft);
            cast(STANDARD, cachedX + 35, muzzleY, aimRight);
        } else if (frame == 137 || frame == 166) {
            aim(shipX, shipY, frame == 137, frame == 166);
        } else if (cycle(frame, 138, 146, 4)) {
            cast(SPINNING, cachedX - 35, muzzleY, aimLeft);
            shotCues++;
        } else if (cycle(frame, 167, 175, 4)) {
            cast(SPINNING, cachedX + 35, muzzleY, aimRight);
            shotCues++;
        }
        sweep(frame, muzzleY);
    }

    private void sweep(int frame, double y) {
        if (frame == 221 || frame == 300) sweepAngle = 130;
        if (frame == 248) sweepAngle = 230;
        if (frame == 327) rightSweepAngle = 230;
        if (cycle(frame, 222, 243, 3) || cycle(frame, 301, 328, 3)) {
            sweepAngle += 15;
            cast(LARGE, cachedX - 35, y, sweepAngle);
            shotCues++;
        } else if (cycle(frame, 249, 270, 3)) {
            sweepAngle -= 15;
            cast(LARGE, cachedX + 35, y, sweepAngle);
            shotCues++;
        }
        if (cycle(frame, 328, 355, 3)) {
            rightSweepAngle -= 15;
            cast(LARGE, cachedX + 35, y, rightSweepAngle);
            shotCues++;
        }
    }

    private void aim(double shipX, double shipY, boolean left, boolean right) {
        double y = cachedY + 7;
        double quadrant = shipY < y ? 0 : 180;
        double denominator = shipY + y;
        if (left) aimLeft = Math.toDegrees(Math.atan((cachedX - 35 - shipX) / denominator)) + quadrant;
        if (right) aimRight = Math.toDegrees(Math.atan((cachedX + 35 - shipX) / denominator)) + quadrant;
    }

    private static boolean cycle(int frame, int first, int last, int interval) {
        return frame >= first && frame <= last && (frame - first) % interval == 0;
    }

    private void cast(int symbol, double x, double y, double heading) {
        casts.add(new EnemyShotCast.Launch(symbol, x, y, heading));
    }
}
