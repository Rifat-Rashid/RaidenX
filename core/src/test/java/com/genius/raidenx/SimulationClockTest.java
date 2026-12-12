package com.genius.raidenx;

import com.genius.raidenx.sim.GameSimulation;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class SimulationClockTest {
    @Test
    public void stageReplayMatchesAtFourSixtyAnd120RenderFramesPerSecond() {
        List<String> reference = openingReplay(60);
        assertEquals(reference, openingReplay(4));
        assertEquals(reference, openingReplay(120));
    }

    @Test
    public void boundsAStallWithoutCarryingItIntoLaterFrames() {
        SimulationClock clock = new SimulationClock();
        assertEquals(30, clock.advance(5));
        assertEquals(0, clock.advance(0));
        assertEquals(6, clock.advance(0.1));
    }

    @Test
    public void resetsTheUnspentFractionWhenPlayIsInterrupted() {
        SimulationClock clock = new SimulationClock();
        assertEquals(0, clock.advance(1d / 120));
        clock.reset();
        assertEquals(0, clock.advance(1d / 120));
        assertEquals(1, clock.advance(1d / 120));
    }

    private static List<String> openingReplay(int framesPerSecond) {
        GameSimulation game = new GameSimulation(73);
        game.start(GameSimulation.Difficulty.NORMAL);
        SimulationClock clock = new SimulationClock();
        List<String> trace = new ArrayList<>();
        for (int frame = 0; frame < framesPerSecond * 12; frame++) {
            int ticks = clock.advance(1d / framesPerSecond);
            for (int tick = 0; tick < ticks; tick++) {
                int time = game.stageTick();
                game.tick(new GameSimulation.Input(false, false, false, time >= 250 && time < 262, true, time == 540));
                trace.add(game.phase() + "," + game.stageFrame() + "," + game.scrollY() + ","
                        + game.shipX() + "," + game.shipY() + "," + game.score() + "," + game.bombs() + ","
                        + game.credits() + "," + game.events());
            }
        }
        assertEquals(720, trace.size());
        return trace;
    }
}
