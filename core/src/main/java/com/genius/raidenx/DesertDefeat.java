package com.genius.raidenx;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** World-space wreck and sprite 315 fragments from a Golden Desert defeat. */
final class DesertDefeat {
    final double x;
    final double y;
    final boolean bossWreck;
    final boolean engine;
    final List<ShipDestruction.Debris> debris;
    private final int burstLength;
    double wreckY;
    int age;

    static boolean matches(int symbol) {
        return symbol == 756 || symbol == 768 || symbol == 773;
    }

    DesertDefeat(int symbol, double x, double y, int burstLength, boolean scrolling, Random random) {
        this.x = x;
        this.y = y;
        wreckY = y;
        bossWreck = symbol == 756;
        engine = symbol == 773;
        int debrisCount = bossWreck ? 20 : engine ? 12 : 16;
        debris = new ArrayList<>(debrisCount);
        this.burstLength = burstLength;
        for (int i = 0; i < debrisCount; i++) debris.add(new ShipDestruction.Debris(x, y, random));
        move(scrolling);
    }

    boolean advance(boolean scrolling) {
        age++;
        move(scrolling);
        return timelineFrame() >= burstLength && !wreckVisible() && debris.isEmpty();
    }

    int timelineFrame() {
        return age + 1;
    }

    private void move(boolean scrolling) {
        debris.removeIf(ShipDestruction.Debris::moveOutsideStage);
        if (scrolling && wreckVisible()) wreckY = (long) ((wreckY + 5.0 / 6.0) * 20) / 20.0;
    }

    boolean wreckVisible() {
        return wreckY < (bossWreck ? 430 : 394);
    }
}
