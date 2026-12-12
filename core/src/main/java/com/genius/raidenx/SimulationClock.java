package com.genius.raidenx;

/** The SWF's 60 Hz gameplay clock, independent of the render cadence. */
final class SimulationClock {
    private static final int TICKS_PER_SECOND = 60;
    // Cover slow, active frames without replaying an entire stall at once.
    private static final int MAX_TICKS_PER_FRAME = 30;

    private double partialTick;

    int advance(double seconds) {
        double ticks = partialTick + Math.min(seconds * TICKS_PER_SECOND, MAX_TICKS_PER_FRAME);
        int wholeTicks = (int) ticks;
        partialTick = ticks - wholeTicks;
        return wholeTicks;
    }

    void reset() {
        partialTick = 0;
    }
}
