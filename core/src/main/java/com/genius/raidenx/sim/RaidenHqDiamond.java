package com.genius.raidenx.sim;

import com.genius.raidenx.sim.WeaponPatterns.Bounds;
import java.util.ArrayList;
import java.util.List;

/** Local state of the 999 shield and the 1004 diamond that replaces it. */
final class RaidenHqDiamond {
    static final int DETECTOR_FRAME = 11;
    static final int REMOVE_FRAME = 14;
    private static final double SCALE_Y = RaidenHqBoss.STAGE_Y_SCALE;
    // Shape 11 through 998/997/12 and 1003/1002/133, respectively.
    private static final Bounds OUTER = new Bounds(-0.05 - 8 * 2.0005188, (-4.4 - 8 * 3.6593018) * SCALE_Y,
            -0.05 + 8 * 2.0005188, (-4.4 + 8 * 3.6593018) * SCALE_Y);
    private static final Bounds INNER = new Bounds(-8 * 0.75019836, -8 * 0.75061035 * SCALE_Y,
            8 * 0.75019836, 8 * 0.75061035 * SCALE_Y);

    final boolean inner;
    final List<EnemyShotCast.Launch> launches = new ArrayList<>(4);
    double cachedX = Double.NaN;
    double cachedY = Double.NaN;
    double heading;
    double shotDelay = 90;
    double spreadHeading = Double.NaN;
    int shotClock;
    int jewelAge;
    int hitTicks;
    int healthFrame;
    boolean gone;
    boolean retiring;

    RaidenHqDiamond(boolean inner) {
        this.inner = inner;
        healthFrame = inner ? 0 : 2;
    }

    Bounds detectorBounds(int frame) {
        return frame >= DETECTOR_FRAME && !gone ? (inner ? INNER : OUTER) : null;
    }

    void aim(double shipX, double shipY) {
        double x = Double.isNaN(cachedX) ? 0 : cachedX;
        double y = Double.isNaN(cachedY) ? 0 : cachedY;
        double dy = shipY - y;
        heading = Math.toDegrees(Math.atan((x - shipX) / dy)) + (dy < 0 ? 0 : 180);
    }

    void cast(int symbol, double offset, double direction) {
        launches.add(new EnemyShotCast.Launch(symbol, cachedX + offset, cachedY, direction));
    }
}
