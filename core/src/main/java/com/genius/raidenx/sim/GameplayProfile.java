package com.genius.raidenx.sim;

import java.util.Locale;

/** Optional wall-time counters for the render thread. No clock reads during normal play. */
public final class GameplayProfile {
    public enum Phase { SIMULATION, CONTACTS, DRAW, AUDIO }
    private static GameplayProfile active;
    private final Thread owner = Thread.currentThread();
    private final long[] nanos = new long[Phase.values().length];
    private final int[] calls = new int[nanos.length];
    private long candidates, tested;

    public static GameplayProfile start() {
        return active = new GameplayProfile();
    }

    public static void stop() { active = null; }

    public static long begin() {
        return active == null || active.owner != Thread.currentThread() ? 0 : System.nanoTime();
    }

    public static void end(Phase phase, long start) {
        if (start == 0) return;
        active.nanos[phase.ordinal()] += System.nanoTime() - start;
        active.calls[phase.ordinal()]++;
    }

    static void pairs(int possible, int selected) {
        if (active != null && active.owner == Thread.currentThread()) {
            active.candidates += possible;
            active.tested += selected;
        }
    }

    public String report(int frames) {
        double unit = 1e6 * frames;
        long contacts = nanos[Phase.CONTACTS.ordinal()];
        return String.format(Locale.ROOT, "wall ms/frame: simulation %.3f, contacts %.3f, draw %.3f, "
                        + "audio %.3f (%d calls), weapon pairs %d/%d",
                (nanos[Phase.SIMULATION.ordinal()] - contacts) / unit, contacts / unit,
                nanos[Phase.DRAW.ordinal()] / unit, nanos[Phase.AUDIO.ordinal()] / unit,
                calls[Phase.AUDIO.ordinal()], tested, candidates);
    }
}
