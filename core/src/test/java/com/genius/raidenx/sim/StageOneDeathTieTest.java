package com.genius.raidenx.sim;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;

public final class StageOneDeathTieTest {
    @Test
    public void sameTickShipBlastRollsFollowTheAuthoredAttachmentOrder() throws Exception {
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        var enterWave = GameSimulation.class.getDeclaredMethod("enterTimelineFrame", int.class);
        enterWave.setAccessible(true);
        var timelineHeld = GameSimulation.class.getDeclaredField("timelineHeld");
        timelineHeld.setAccessible(true);
        var deathTicks = GameSimulation.class.getDeclaredField("deathTicks");
        deathTicks.setAccessible(true);
        var deathDuration = GameSimulation.class.getDeclaredField("DEATH_TICKS");
        deathDuration.setAccessible(true);
        var blastTargets = GameSimulation.class.getDeclaredField("shipBlastTargets");
        blastTargets.setAccessible(true);

        for (var entry : recordedWaves().entrySet()) {
            int wave = entry.getKey();
            var random = new RecordedRandom(wave, entry.getValue());
            GameSimulation game = constructor.newInstance(random);
            game.start(GameSimulation.Difficulty.NORMAL);
            while (game.phase() == GameSimulation.Phase.LAUNCHING) game.tick(GameSimulation.Input.NONE);
            enterWave.invoke(game, wave);
            timelineHeld.setBoolean(game, true);
            deathTicks.setInt(game, deathDuration.getInt(null));
            random.game = game;
            random.targets = (List<?>) blastTargets.get(game);

            assertEquals("Stage 1 wave " + wave + " attachment count", random.draws.size(), game.enemies().size());
            for (int step = 0; step < 20 && random.nextDraw == 0; step++) game.tick(GameSimulation.Input.NONE);
            assertEquals("Stage 1 wave " + wave + " rolls on the first active tick", random.draws.size(),
                    random.nextDraw);
        }
    }

    private static Map<Integer, List<Draw>> recordedWaves() throws Exception {
        Map<Integer, List<Draw>> entries = new LinkedHashMap<>();
        var resource = StageOneDeathTieTest.class.getResourceAsStream("/raidenx/mildew-forest-death-ties.csv");
        assertNotNull(resource);
        try (var reader = new BufferedReader(new InputStreamReader(resource, StandardCharsets.UTF_8))) {
            assertEquals("wave,registration_tick,draw_tick,actor_depth,attachment_index,bound,roll", reader.readLine());
            for (String line; (line = reader.readLine()) != null;) {
                String[] fields = line.split(",");
                assertEquals(fields[1], fields[2]);
                int wave = Integer.parseInt(fields[0]);
                entries.computeIfAbsent(wave, ignored -> new ArrayList<>()).add(new Draw(
                        Integer.parseInt(fields[3]), Integer.parseInt(fields[4]), Integer.parseInt(fields[5]),
                        Integer.parseInt(fields[6])));
            }
        }
        assertEquals(List.of(22, 51, 69, 81, 99), new ArrayList<>(entries.keySet()));
        return entries;
    }

    private static final class Draw {
        final int sourceDepth;
        final int attachmentIndex;
        final int bound;
        final int roll;

        Draw(int sourceDepth, int attachmentIndex, int bound, int roll) {
            this.sourceDepth = sourceDepth;
            this.attachmentIndex = attachmentIndex;
            this.bound = bound;
            this.roll = roll;
        }
    }

    private static final class RecordedRandom extends Random {
        final int wave;
        final List<Draw> draws;
        GameSimulation game;
        List<?> targets;
        int nextDraw;

        RecordedRandom(int wave, List<Draw> draws) {
            super(0);
            this.wave = wave;
            this.draws = draws;
        }

        @Override
        public int nextInt(int bound) {
            if (targets == null || targets.isEmpty()) return super.nextInt(bound);
            Draw expected = draws.get(nextDraw);
            String label = "Stage 1 wave " + wave + ", source depth " + expected.sourceDepth;
            assertSame(label + " detector", game.enemies().get(expected.attachmentIndex), targets.get(nextDraw));
            assertEquals(label + " RNG bound", expected.bound, bound);
            nextDraw++;
            return expected.roll;
        }
    }
}
