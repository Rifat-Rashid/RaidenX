package com.genius.raidenx.sim;

import com.genius.raidenx.sim.WeaponPatterns.Bounds;

/** A detector in stage coordinates, valid only for the current contact pass. */
final class ContactBounds {
    double x, y, halfWidth, halfHeight;
    private long left, top, right, bottom;
    private boolean twips;

    void place(Bounds shape, double originX, double originY, double cosine, double sine) {
        // Keep the order of operations used by Bounds.overlapsInTwips at half-twip edges.
        set(originX + shape.centerX() * cosine - shape.centerY() * sine,
                originY + shape.centerX() * sine + shape.centerY() * cosine,
                shape.halfWidth() * Math.abs(cosine) + shape.halfHeight() * Math.abs(sine),
                shape.halfWidth() * Math.abs(sine) + shape.halfHeight() * Math.abs(cosine), true);
    }

    void set(double x, double y, double hw, double hh, boolean twips) {
        this.x = x;
        this.y = y;
        halfWidth = hw;
        halfHeight = hh;
        this.twips = twips;
        if (twips) {
            left = Math.round((x - hw) * 20);
            right = Math.round((x + hw) * 20);
            top = Math.round((y - hh) * 20);
            bottom = Math.round((y + hh) * 20);
        }
    }

    boolean overlaps(ContactBounds target) {
        if (!target.twips) return overlaps(target.x, target.y, target.halfWidth, target.halfHeight);
        return left <= target.right && target.left <= right && top <= target.bottom && target.top <= bottom;
    }

    boolean overlaps(double tx, double ty, double hw, double hh) {
        return Math.abs(tx - x) <= hw + halfWidth && Math.abs(ty - y) <= hh + halfHeight;
    }
}
