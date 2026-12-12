package com.genius.raidenx;

import com.genius.raidenx.sim.GameSimulation.EventPosition;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Native state for sprite 657's defeat, the root wreck, and its sprite 315 fragments. */
final class RockyHarbourDefeat {
    private static final int DEBRIS_COUNT = 32;
    final double x;
    final double y;
    final double turretRotation;
    final List<ShipDestruction.Debris> debris = new ArrayList<>(DEBRIS_COUNT);
    private final int animationLength;
    double wreckY;
    int age;

    RockyHarbourDefeat(EventPosition defeat, int animationLength, boolean scrolling, Random random) {
        x = defeat.x();
        y = defeat.y();
        turretRotation = defeat.turretRotation();
        wreckY = defeat.attachmentY();
        this.animationLength = animationLength;
        for (int i = 0; i < DEBRIS_COUNT; i++) debris.add(new ShipDestruction.Debris(x, wreckY, random));
        move(scrolling, false);
    }

    boolean advance(boolean scrolling, boolean results) {
        age++;
        move(scrolling, results);
        return age >= animationLength && !wreckVisible() && debris.isEmpty();
    }

    boolean wreckVisible() { return wreckY < 430; }

    private void move(boolean scrolling, boolean results) {
        debris.removeIf(ShipDestruction.Debris::moveOutsideStage);
        if (scrolling && wreckVisible()) {
            wreckY = (long) ((wreckY + 5.0 / 6.0) * 20) / 20.0;
            if (results) wreckY = (long) ((wreckY + 4.0 / 3.0) * 20) / 20.0;
        }
    }
}
