package com.genius.raidenx.sim;

import com.genius.raidenx.sim.WeaponPatterns.Bounds;

/** The hitTest clips and border placements from the original enemy projectile timelines. */
final class EnemyShotBounds {
    static final int LIFETIME = 137;
    private static final double SHIP_HALF_WIDTH = 2 * 0.9980011;
    static final Bounds SHIP = new Bounds(-SHIP_HALF_WIDTH, -2, SHIP_HALF_WIDTH, 2);

    private static final Bounds STANDARD = new Bounds(-4, -4, 4, 4);
    private static final Bounds LARGE = new Bounds(-5, -5, 5, 5);
    private static final Bounds SPINNING = new Bounds(-4.95, -5, 5, 5);
    private static final double SPIN_SCALE_X = 0.99508667;
    // Use the exact tick angle (even past 360 degrees) for Flash edge rounding.
    private static final double[] SPIN_COS = new double[256], SPIN_SIN = new double[256];
    static {
        for (int i = 0; i < SPIN_COS.length; i++) {
            double angle = Math.toRadians(10.0 * i);
            SPIN_COS[i] = Math.cos(angle);
            SPIN_SIN[i] = Math.sin(angle);
        }
    }
    private static final double SIDE_HALF_WIDTH = 150 * 0.21331787;
    private final Bounds upper, lower, west, east;

    EnemyShotBounds(double top, double bottom) {
        upper = new Bounds(-150, top - 96, 450, top - 32);
        lower = new Bounds(-150, bottom + 32, 450, bottom + 96);
        west = new Bounds(-64 - SIDE_HALF_WIDTH, top - 150, -64 + SIDE_HALF_WIDTH, bottom + 150);
        east = new Bounds(364 - SIDE_HALF_WIDTH, top - 150, 364 + SIDE_HALF_WIDTH, bottom + 150);
    }

    static boolean spins(int symbol) { return symbol == 230 || symbol == 589; }

    static Bounds rotated(int symbol, double direction, int motionTicks) {
        double heading = Math.toRadians(direction);
        return oriented(symbol, Math.cos(heading), Math.sin(heading), motionTicks);
    }

    static Bounds oriented(int symbol, double c, double s, int motionTicks) {
        if (spins(symbol)) {
            // The inner 231 clip rotates under its scaled 232 placement in shot5 and shot7.
            boolean cached = motionTicks >= 0 && motionTicks < SPIN_COS.length;
            double cs = cached ? SPIN_COS[motionTicks] : Math.cos(Math.toRadians(10.0 * motionTicks));
            double ss = cached ? SPIN_SIN[motionTicks] : Math.sin(Math.toRadians(10.0 * motionTicks));
            return SPINNING.transformed(c * SPIN_SCALE_X * cs - s * ss, -c * SPIN_SCALE_X * ss - s * cs,
                    s * SPIN_SCALE_X * cs + c * ss, -s * SPIN_SCALE_X * ss + c * cs);
        }
        Bounds shape = symbol == 226 || symbol == 565 || symbol == 567 ? LARGE : STANDARD;
        return shape.transformed(c, -s, s, c);
    }

    boolean hitsBorder(Bounds shot, double x, double y) {
        double cx = x + shot.centerX();
        double cy = y + shot.centerY();
        long left = Math.round((cx - shot.halfWidth()) * 20);
        long right = Math.round((cx + shot.halfWidth()) * 20);
        long top = Math.round((cy - shot.halfHeight()) * 20);
        long bottom = Math.round((cy + shot.halfHeight()) * 20);
        return touches(upper, left, right, top, bottom) || touches(east, left, right, top, bottom)
                || touches(lower, left, right, top, bottom) || touches(west, left, right, top, bottom);
    }

    private static boolean touches(Bounds border, long left, long right, long top, long bottom) {
        return left <= Math.round((border.centerX() + border.halfWidth()) * 20)
                && right >= Math.round((border.centerX() - border.halfWidth()) * 20)
                && top <= Math.round((border.centerY() + border.halfHeight()) * 20)
                && bottom >= Math.round((border.centerY() - border.halfHeight()) * 20);
    }
}
