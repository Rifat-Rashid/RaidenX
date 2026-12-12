package com.genius.raidenx.sim;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class ContactBoundsTest {
    @Test public void matchesOriginalDetectorAtTouchingEdgesAndNegativeCoordinates() {
        WeaponPatterns.Bounds shape = new WeaponPatterns.Bounds(-4.95, -8.3, 5, 6);
        ContactBounds shot = new ContactBounds(), target = new ContactBounds();
        for (int angle = -360; angle <= 360; angle++) {
            double radians = Math.toRadians(angle);
            shot.place(shape, 73.75, -116.125, Math.cos(radians), Math.sin(radians));
            for (int edge = -6; edge <= 6; edge++) {
                double x = shot.x + shot.halfWidth + 2 + edge * .0125;
                for (boolean twips : new boolean[] {true, false}) {
                    target.set(x, -116, 2, 8, twips);
                    boolean expected = twips ? shape.overlapsInTwips(73.75, -116.125, angle, x, -116, 2, 8)
                            : shape.overlaps(73.75, -116.125, angle, x, -116, 2, 8);
                    assertEquals(expected, shot.overlaps(target));
                }
            }
        }
    }
}
