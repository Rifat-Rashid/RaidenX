package com.genius.raidenx;

import java.util.Random;

/** Motion and display values for sprite 27 in the title and sponsor fly-by. */
final class StarMotion {
    float x;
    float y;
    float width;
    float opacity;
    double speed;

    static StarMotion[] create(int count) {
        StarMotion[] stars = new StarMotion[count];
        for (int index = 0; index < count; index++) stars[index] = new StarMotion();
        return stars;
    }

    void place(Random random, double minimumY, double maximumY) {
        x = position(random.nextDouble() * 250 + 25);
        y = position(random.nextDouble() * (maximumY - minimumY) + minimumY);
        setAppearance(random);
    }

    void move(Random random, double borderY, double recycleOriginY) {
        y = position(Math.round(y * 20) / 20.0 + speed);
        if (y >= borderY) {
            double size = setAppearance(random);
            x = position(random.nextDouble() * 250 + 25);
            y = position(recycleOriginY - size);
        }
    }

    private double setAppearance(Random random) {
        speed = random.nextDouble() * 9 + 1;
        double size = random.nextDouble() * 5 + 1;
        width = Math.round(size * 10) / 10f;
        opacity = (int) ((random.nextDouble() * 70 + 10) * 256 / 100) / 256f;
        return size;
    }

    private static float position(double value) { return (long) (value * 20) / 20f; }
}
