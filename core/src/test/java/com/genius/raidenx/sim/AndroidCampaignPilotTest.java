package com.genius.raidenx.sim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayDeque;
import java.util.Random;
import java.util.function.BooleanSupplier;
import org.junit.Test;

public final class AndroidCampaignPilotTest {
    private static final int DECISION_TICKS = 2;

    @Test
    public void clearsConsecutiveStagesAndContinuesAfterDelayedKeyDelivery() {
        for (int seed : new int[] {1, 12}) {
            GameSimulation game = new GameSimulation(seed);
            game.start(GameSimulation.Difficulty.EASY);
            for (int stage = 1; stage <= 8; stage++) {
                final int number = stage;
                String label = "Seed " + seed + ", stage " + stage;
                assertTrue(label + " controls did not open", waitWithoutInput(game,
                        () -> game.stageNumber() == number && game.controlsEnabled(), 5_000));
                flyStage(game, seed, stage);
                assertEquals(label, GameSimulation.Phase.STAGE_CLEAR, game.phase());
                assertTrue(label + " Results did not open",
                        waitWithoutInput(game, game::stageResultsReady, 3_000));
                if (stage < 8) assertTrue(label + " Continue was unavailable", game.advanceStage());
            }
            int scoreAtResults = game.score();
            assertTrue(game.advanceStage());
            assertEquals(GameSimulation.Phase.ENDING, game.phase());
            assertTrue(waitWithoutInput(game, game::endingContinueAvailable, 20_000));
            assertTrue(game.continueCampaign());
            assertEquals(2, game.missionNumber());
            assertEquals(1, game.stageNumber());
            assertEquals(scoreAtResults + 1_000_000, game.score());
        }
    }

    private static boolean waitWithoutInput(GameSimulation game, BooleanSupplier ready, int limit) {
        for (int elapsed = 0; elapsed < limit && !ready.getAsBoolean(); elapsed++) {
            game.tick(GameSimulation.Input.NONE);
        }
        return ready.getAsBoolean();
    }

    private static void flyStage(GameSimulation game, int seed, int stage) {
        AndroidCampaignPilot pilot = new AndroidCampaignPilot();
        KeyDelivery keys = new KeyDelivery(seed * 17L + stage);
        Random polls = new Random(seed * 53L + stage);
        int nextDecision = game.stageTick();
        int previousDecision = nextDecision - DECISION_TICKS;
        for (int elapsed = 0; elapsed < 16_000 && game.phase() == GameSimulation.Phase.PLAYING; elapsed++) {
            int tick = game.stageTick();
            GameSimulation.Input applied = keys.sample(tick);
            if (tick >= nextDecision) {
                keys.submit(pilot.input(game, applied, Math.min(6, tick - previousDecision)), tick);
                previousDecision = tick;
                nextDecision = tick + DECISION_TICKS + polls.nextInt(4);
            }
            game.tick(applied);
        }
    }

    private static final class KeyDelivery {
        private final ArrayDeque<Edge> queue = new ArrayDeque<>();
        private final Random delays;
        private int requested;
        private int applied;
        private int lastDelivery;

        KeyDelivery(long seed) {
            delays = new Random(seed);
        }

        void submit(GameSimulation.Input input, int tick) {
            int next = (input.up() ? 1 : 0) | (input.down() ? 2 : 0)
                    | (input.left() ? 4 : 0) | (input.right() ? 8 : 0)
                    | (input.fire() ? 16 : 0) | (input.bomb() ? 32 : 0);
            int changed = requested ^ next;
            if (changed == 0) return;
            int delay = 2 + delays.nextInt(5);
            // Like Android instrumentation, send releases before pressing the replacement keys.
            enqueue(changed & ~next, tick + delay, false);
            enqueue(changed & next, tick + delay, true);
            requested = next;
        }

        private void enqueue(int keys, int tick, boolean down) {
            for (int bit = 1; bit <= 32; bit <<= 1) {
                if ((keys & bit) == 0) continue;
                lastDelivery = Math.max(lastDelivery, tick + (delays.nextInt(5) == 0 ? 1 : 0));
                queue.addLast(new Edge(lastDelivery, bit, down));
            }
        }

        GameSimulation.Input sample(int tick) {
            while (!queue.isEmpty() && queue.peekFirst().tick <= tick) {
                Edge edge = queue.removeFirst();
                applied = edge.down ? applied | edge.key : applied & ~edge.key;
            }
            return new GameSimulation.Input((applied & 1) != 0, (applied & 2) != 0,
                    (applied & 4) != 0, (applied & 8) != 0, (applied & 16) != 0, (applied & 32) != 0);
        }
    }

    private static final class Edge {
        final int tick;
        final int key;
        final boolean down;

        Edge(int tick, int key, boolean down) {
            this.tick = tick;
            this.key = key;
            this.down = down;
        }
    }
}
