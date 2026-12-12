package com.genius.raidenx.sim;

import com.genius.raidenx.sim.WeaponPatterns.Bounds;

/** The moving 1006 timeline and its nested 1005 health and turret callbacks. */
final class RaidenHqTank {
    static final int TURRET_FRAME = 31;
    static final int HOLD_FRAME = 90;
    static final int BORDER_FRAME = 92;
    static final int REMOVE_FRAME = 93;
    static final double WRECK_LIMIT = 372;
    private static final double BOTTOM_BORDER = 382;
    private static final double BODY_BOTTOM = 16.65;
    private static final double SCALE_Y = RaidenHqBoss.STAGE_Y_SCALE;
    // 1005 depth 3 → 562 depth 9 → detector 12, with the parent fly offset applied separately.
    static final Bounds DETECTOR = new Bounds(-0.45 - 8 * 1.1499023, (0.1 - 8 * 1.3721313) * SCALE_Y,
            -0.45 + 8 * 1.1499023, (0.1 + 8 * 1.3721313) * SCALE_Y);

    double cachedX = Double.NaN;
    double cachedY = Double.NaN;
    double heading = 180;
    private int turning;
    int healthFrame = 1;
    boolean gone;
    int hitTicks;
    int shotClock;
    int shotFrame;
    EnemyShotCast.Launch launch;

    void aim(double shipX, double shipY, boolean shipGone) {
        double dx = shipGone ? 0 : shipX - cachedX;
        double dy = cachedY - (shipGone ? 400 : shipY);
        double hypotenuse = Math.hypot(dx, dy);
        if (hypotenuse == 0) return;
        double theta = Math.toDegrees(Math.asin(dx / hypotenuse));
        double target = dy < 0 ? 180 - theta : theta;
        double distance = Math.abs(target - heading);
        if (distance < 10 || distance > 350) {
            heading = target;
            turning = 0;
        } else if (heading < target && turning < 5) {
            turning++;
        } else if (heading > target && turning > -5) {
            turning--;
        }
        heading += turning;
    }

    static double flyOffset(int frame) {
        return StageEightMotion.RTANK2[(Math.min(frame, HOLD_FRAME) - 1) * 2 + 1] / 20.0;
    }

    boolean crossesBorder(int frame) {
        return frame >= TURRET_FRAME && (cachedY + BODY_BOTTOM) * SCALE_Y >= BOTTOM_BORDER;
    }

    boolean detectorActive(int frame) {
        return frame >= TURRET_FRAME && frame < BORDER_FRAME && !gone;
    }

    void tryFire(int age, int frame, boolean shipCanBeTargeted) {
        if (++shotClock <= 120) return;
        shotClock = 0;
        if (!shipCanBeTargeted) return;
        // Frame 91 immediately seeks back to 90, so the observer never sees its pose.
        shotFrame = frame == HOLD_FRAME && age % 2 == 0 ? HOLD_FRAME + 1 : frame;
        double angle = Math.toRadians(heading + 180);
        launch = new EnemyShotCast.Launch(EnemyShotCast.LARGE,
                cachedX - 10 * Math.sin(angle), cachedY + 10 * Math.cos(angle), heading);
    }
}
