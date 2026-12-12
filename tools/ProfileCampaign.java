import com.genius.raidenx.sim.AndroidCampaignPilot;
import com.genius.raidenx.sim.GameSimulation;
import com.genius.raidenx.sim.GameplayProfile;
import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** Host benchmark. Measure simulation ticks only, excluding pilot decisions and transitions. */
public final class ProfileCampaign {
    private static final int WARMUP = 4;

    public static void main(String[] args) {
        ThreadMXBean memory = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!memory.isThreadAllocatedMemoryEnabled()) memory.setThreadAllocatedMemoryEnabled(true);
        double[] timings = new double[5];
        long[] allocations = new long[timings.length];
        for (int run = -WARMUP; run < timings.length; run++) {
            GameSimulation game = new GameSimulation(1);
            double top = -116, bottom = top + 2400 / 3.6;
            game.setPortraitFlightBounds(top, bottom);
            game.start(GameSimulation.Difficulty.HARD);
            int ticks = 0;
            long nanos = 0, bytes = 0;
            GameplayProfile profile = GameplayProfile.start();
            try {
                for (int stage = 1; stage <= 8; stage++) {
                    advance(game, game::controlsEnabled);
                    AndroidCampaignPilot pilot = new AndroidCampaignPilot(0, Math.ceil(top + 15), Math.floor(bottom - 15));
                    GameSimulation.Input input = GameSimulation.Input.NONE;
                    for (int i = 0; i < 25_000 && game.phase() == GameSimulation.Phase.PLAYING; i++) {
                        input = pilot.input(game, input, 1);
                        long allocated = memory.getCurrentThreadAllocatedBytes();
                        long start = System.nanoTime();
                        long clock = GameplayProfile.begin();
                        game.tick(input);
                        GameplayProfile.end(GameplayProfile.Phase.SIMULATION, clock);
                        nanos += System.nanoTime() - start;
                        bytes += memory.getCurrentThreadAllocatedBytes() - allocated;
                        ticks++;
                    }
                    if (game.phase() != GameSimulation.Phase.STAGE_CLEAR) throw new AssertionError("Stage " + stage);
                    advance(game, game::stageResultsReady);
                    if (!game.advanceStage()) throw new AssertionError("Cannot leave stage " + stage);
                }
            } finally {
                GameplayProfile.stop();
            }
            if (run < 0) continue;
            timings[run] = nanos / (1e3 * ticks);
            allocations[run] = bytes / ticks;
            System.out.printf(Locale.ROOT, "%d ticks, score %d, %.3f us/tick, %d bytes/tick, %s%n",
                    ticks, game.score(), timings[run], allocations[run], profile.report(ticks));
        }
        Arrays.sort(timings);
        Arrays.sort(allocations);
        System.out.printf(Locale.ROOT, "Median %.3f us/tick, %d bytes/tick%n", timings[2], allocations[2]);
    }

    private static void advance(GameSimulation game, BooleanSupplier ready) {
        for (int frame = 0; frame < 5_000 && !ready.getAsBoolean(); frame++) game.tick(GameSimulation.Input.NONE);
        if (!ready.getAsBoolean()) throw new AssertionError("Stalled transition at stage " + game.stageNumber());
    }
}
