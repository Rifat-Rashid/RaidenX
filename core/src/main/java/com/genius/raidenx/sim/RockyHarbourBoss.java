package com.genius.raidenx.sim;

import java.util.ArrayList;
import java.util.List;
import static com.genius.raidenx.sim.EnemyShotCast.DOUBLE;
import static com.genius.raidenx.sim.EnemyShotCast.FAN;
import static com.genius.raidenx.sim.EnemyShotCast.LARGE;
import static com.genius.raidenx.sim.EnemyShotCast.STANDARD;
import static com.genius.raidenx.sim.EnemyShotCast.TURRET;

/** Live callbacks and frame actions from Rocky Harbour's boss sprite 658. */
final class RockyHarbourBoss {
    static final int DETECTOR_FRAME = 12;
    final List<EnemyShotCast.Launch> casts = new ArrayList<>(6);
    double cachedY;
    double bearing = 180;
    double turretRotation;
    boolean volleyCue;
    int damageAge = -1;
    int hitTicks;
    private int passes;
    private int turning;
    private double aimLeft;
    private double aimRight;
    private double aimFarLeft;
    private double aimFarRight;
    private double aimCenter;

    int nextFrame(int frame) {
        // Frame 180 jumps to 181 or 185. Frames 184 and 251 jump to 30.
        if (frame == 179) return ++passes == 1 ? 181 : 185;
        if (frame == 183 || frame == 250) return 30;
        return frame + 1;
    }

    double approach(double localY, boolean scrolling) {
        cachedY = localY;
        return localY < 64 && scrolling ? (long) ((localY + 5.0 / 6.0) * 20) / 20.0 : 64;
    }

    void updateShell(boolean damaged) {
        if (damaged) damageAge++;
        if (hitTicks > 0) hitTicks--;
    }

    void updateFire(int frame, int age, double x, double shipX, double shipY, boolean shipGone) {
        casts.clear();
        volleyCue = false;
        if (x != shipX || cachedY != shipY) {
            bearing = aim(x, cachedY, shipX, shipY, shipY - cachedY);
        }
        turretRotation = bearing + 180;
        if (age % 121 == 0) {
            double angle = Math.toRadians(turretRotation);
            cast(TURRET, x - 42 * Math.sin(angle), cachedY + 42 * Math.cos(angle), bearing);
        }
        switch (frame) {
            case 30:
                latch(x, -24, 24, 32, shipX, shipY);
                aimFarLeft = muzzleAim(x - 59, 50, shipX, shipY);
                aimFarRight = muzzleAim(x + 59, 50, shipX, shipY);
                break;
            case 31:
                firePair(STANDARD, x, -24, 24, 32);
                // Both placements are absolute inside _root.itemc.
                cast(STANDARD, -59, 50, aimFarLeft);
                cast(STANDARD, 59, 50, aimFarRight);
                break;
            case 61: latch(x, -54, 54, 68, shipX, shipY); break;
            case 62:
                firePair(LARGE, x, -54, 54, 68);
                volleyCue = true;
                break;
            case 86: case 91:
                cast(LARGE, x - 35, cachedY, 250);
                cast(LARGE, x + 35, cachedY, 110);
                volleyCue = true;
                break;
            case 121: latch(x, -61, 59, 0, shipX, shipY); break;
            case 122: firePair(FAN, x, -61, 59, 0); break;
            case 141: latch(x, -48, 48, 4, shipX, shipY); break;
            case 142: firePair(DOUBLE, x, -48, 48, 4); break;
            case 181: latch(x, -45, 44, 38, shipX, shipY); break;
            case 182: firePair(STANDARD, x, -45, 44, 38); break;
            case 186:
                latch(x, -15, 14, 50, shipX, shipY);
                aimCenter = muzzleAim(x, 50, shipX, shipY);
                break;
            case 187: case 192: case 197: case 202: case 207:
                fireLateBurst(frame, x);
                break;
            default: break;
        }
        if (frame >= DETECTOR_FRAME) turnDetector(x, shipX, shipY, shipGone);
    }

    private void turnDetector(double x, double shipX, double shipY, boolean shipGone) {
        double target = shipGone ? 180 : Math.toDegrees(Math.atan2(shipX - x, cachedY - shipY));
        if (target < -90) target += 360;
        double difference = Math.abs(bearing - target);
        if (difference < 10 || difference > 350) {
            bearing = target;
            turning = 0;
        }
        if (bearing < target && turning < 5) turning++;
        else if (bearing > target && turning > -5) turning--;
        bearing += turning;
    }

    private void latch(double x, double left, double right, double muzzleY, double shipX, double shipY) {
        aimLeft = muzzleAim(x + left, muzzleY, shipX, shipY);
        aimRight = muzzleAim(x + right, muzzleY, shipX, shipY);
    }

    private double muzzleAim(double x, double muzzleY, double shipX, double shipY) {
        // These frame actions use the sum of the ship Y and the muzzle Y in the denominator.
        return aim(x, cachedY + muzzleY, shipX, shipY, shipY + cachedY + muzzleY);
    }

    private static double aim(double x, double y, double shipX, double shipY, double denominator) {
        return Math.toDegrees(Math.atan((x - shipX) / denominator)) + (shipY < y ? 0 : 180);
    }

    private void firePair(int symbol, double x, double left, double right, double y) {
        cast(symbol, x + left, cachedY + y, aimLeft);
        cast(symbol, x + right, cachedY + y, aimRight);
    }

    private void fireLateBurst(int frame, double x) {
        boolean lowRightFirst = frame == 192 || frame == 197 || frame == 207;
        cast(LARGE, x - 15, cachedY + 50, aimLeft + 20);
        cast(LARGE, x - 15, cachedY + 50, aimLeft + 40);
        cast(LARGE, x + 14, cachedY + (lowRightFirst ? 100 : 50), aimRight - 20);
        cast(LARGE, x + 14, cachedY + (lowRightFirst ? 50 : 100), aimRight - 40);
        if (frame != 187) cast(LARGE, x, x + 50, aimCenter);
        volleyCue = true;
    }

    private void cast(int symbol, double x, double y, double direction) {
        casts.add(new EnemyShotCast.Launch(symbol, x, y, direction));
    }
}
