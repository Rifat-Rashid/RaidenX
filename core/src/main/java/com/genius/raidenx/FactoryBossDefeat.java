package com.genius.raidenx;

import com.genius.raidenx.sim.GameSimulation.EventPosition;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Fixed animation state for departing a Factory boss phase and its root-level debris. */
final class FactoryBossDefeat {
    static final int WRECK_TICK = 77;
    private static final int GROUND_END = 99;
    private static final int AIR_END = 28;
    final int symbol;
    final double x;
    final double y;
    final int shellAge;
    final int smokeAge;
    final List<ShipDestruction.Debris> debris;
    double localY;
    int age = 1;

    FactoryBossDefeat(EventPosition event, double stageScaleY, Random random) {
        symbol = event.symbolId();
        x = event.x();
        y = event.y();
        localY = Math.round(y * 20 / stageScaleY) / 20.0;
        shellAge = event.actorAge();
        smokeAge = event.actorDamageAge();
        int count = isGround() ? 32 : 24;
        debris = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ShipDestruction.Debris piece = new ShipDestruction.Debris(event.attachmentX(), event.attachmentY(), random);
            if (!piece.moveOutsideStage()) debris.add(piece);
        }
    }

    boolean isGround() { return symbol == FactoryBossArtwork.GROUND; }

    boolean advance(boolean scrolling) {
        age++;
        if (isGround() && (age <= WRECK_TICK || scrolling)) localY = (long) ((localY + 5.0 / 6.0) * 20) / 20.0;
        debris.removeIf(ShipDestruction.Debris::moveOutsideStage);
        return age >= (isGround() ? GROUND_END : AIR_END) && !wreckVisible() && debris.isEmpty();
    }

    boolean wreckVisible() { return isGround() && age >= WRECK_TICK && localY < 432; }
}
