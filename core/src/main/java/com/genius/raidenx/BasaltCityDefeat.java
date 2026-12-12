package com.genius.raidenx;

import com.genius.raidenx.sim.GameSimulation.EventPosition;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** The carrier's fixed defeat poses and detached root debris. */
final class BasaltCityDefeat {
    private static final int DEBRIS_COUNT = 24;
    final double x;
    final double y;
    final int shellAge;
    final int smokeAge;
    final List<ShipDestruction.Debris> debris = new ArrayList<>(DEBRIS_COUNT);
    private final int animationLength;
    int age = 1;

    BasaltCityDefeat(EventPosition event, int animationLength, Random random) {
        x = event.x();
        y = event.y();
        shellAge = event.actorAge();
        smokeAge = event.actorDamageAge();
        this.animationLength = animationLength;
        for (int i = 0; i < DEBRIS_COUNT; i++) {
            ShipDestruction.Debris piece = new ShipDestruction.Debris(x, event.attachmentY(), random);
            if (!piece.moveOutsideStage()) debris.add(piece);
        }
    }

    boolean advance() {
        age++;
        debris.removeIf(ShipDestruction.Debris::moveOutsideStage);
        return age >= animationLength && debris.isEmpty();
    }
}
