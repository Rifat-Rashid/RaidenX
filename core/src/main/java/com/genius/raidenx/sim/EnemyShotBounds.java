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
    private static final Bounds TOP = new Bounds(-150, -96, 450, -32);
    private static final Bounds BOTTOM = new Bounds(-150, 382, 450, 446);
    private static final double SIDE_HALF_WIDTH = 150 * 0.21331787;
    private static final Bounds LEFT = new Bounds(-64 - SIDE_HALF_WIDTH, -150, -64 + SIDE_HALF_WIDTH, 500);
    private static final Bounds RIGHT = new Bounds(364 - SIDE_HALF_WIDTH, -150, 364 + SIDE_HALF_WIDTH, 500);

    private EnemyShotBounds() { }

    static boolean spins(int symbol) { return symbol == 230 || symbol == 589; }

    static Bounds rotated(int symbol, double direction, int motionTicks) {
        double heading = Math.toRadians(direction);
        if (spins(symbol)) {
            // The inner 231 clip rotates under its scaled 232 placement in shot5 and shot7.
            double spin = Math.toRadians(10.0 * motionTicks);
            double c = Math.cos(heading), s = Math.sin(heading);
            double cs = Math.cos(spin), ss = Math.sin(spin);
            return SPINNING.transformed(c * SPIN_SCALE_X * cs - s * ss, -c * SPIN_SCALE_X * ss - s * cs,
                    s * SPIN_SCALE_X * cs + c * ss, -s * SPIN_SCALE_X * ss + c * cs);
        }
        Bounds shape = symbol == 226 || symbol == 565 || symbol == 567 ? LARGE : STANDARD;
        return shape.rotated(heading);
    }

    static boolean hitsBorder(Bounds shot, double x, double y) {
        double cx = x + shot.centerX();
        double cy = y + shot.centerY();
        long left = Math.round((cx - shot.halfWidth()) * 20);
        long right = Math.round((cx + shot.halfWidth()) * 20);
        long top = Math.round((cy - shot.halfHeight()) * 20);
        long bottom = Math.round((cy + shot.halfHeight()) * 20);
        return touches(TOP, left, right, top, bottom) || touches(RIGHT, left, right, top, bottom)
                || touches(BOTTOM, left, right, top, bottom) || touches(LEFT, left, right, top, bottom);
    }

    private static boolean touches(Bounds border, long left, long right, long top, long bottom) {
        return left <= Math.round((border.centerX() + border.halfWidth()) * 20)
                && right >= Math.round((border.centerX() - border.halfWidth()) * 20)
                && top <= Math.round((border.centerY() + border.halfHeight()) * 20)
                && bottom >= Math.round((border.centerY() - border.halfHeight()) * 20);
    }
}
