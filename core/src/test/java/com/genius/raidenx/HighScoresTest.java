package com.genius.raidenx;

import com.badlogic.gdx.Preferences;
import com.genius.raidenx.sim.GameSimulation;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

import static com.genius.raidenx.sim.GameSimulation.Difficulty.*;
import static org.junit.Assert.*;

public class HighScoresTest {
    private final Map<String, String> data = new HashMap<>();
    private int writes;
    private final Preferences preferences = (Preferences) Proxy.newProxyInstance(Preferences.class.getClassLoader(),
            new Class<?>[]{Preferences.class}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getString": return data.getOrDefault(args[0], (String) args[1]);
                    case "putString": data.put((String) args[0], (String) args[1]); return proxy;
                    case "flush": writes++; return null;
                    default: throw new AssertionError(method.getName());
                }
            });

    @Test public void topTenAreStableAcrossRestartAndTiesDoNotDisplaceExistingRuns() {
        HighScores scores = new HighScores(preferences);
        for (int points = 1; points <= 11; points++) scores.record(NORMAL, points, 1, 1);
        scores.record(NORMAL, 2, 8, 2);
        assertNull(scores.latest());
        assertEquals(11, writes);
        scores.record(NORMAL, 11, 7, 2);
        assertFalse(scores.newRecord());
        HighScores restored = new HighScores(preferences);
        restored.browse(NORMAL);
        assertEquals(1, restored.row(0).stage);
        assertEquals("2-7", restored.row(1).stageText);
        assertEquals(3, restored.row(9).points);
        assertEquals(12, writes);
    }

    @Test public void resultsPersistBeforeNameEntryAndRenameDoesNotDuplicateTheRun() {
        HighScores scores = new HighScores(preferences);
        scores.record(HARD, 100, 4, 2);
        assertTrue(scores.newRecord());
        HighScores early = new HighScores(preferences);
        early.browse(HARD);
        assertEquals("PILOT", early.row(0).name);
        scores.openResult();
        for (char c : "a!b1c2XYZ".toCharArray()) scores.type(c);
        assertEquals("AB1C2", scores.draft());
        scores.type('\b');
        scores.type('3');
        scores.finishName(true);
        scores.openResult();
        scores.type('Z');
        scores.finishName(false);
        HighScores restored = new HighScores(preferences);
        restored.browse(HARD);
        assertEquals("AB1C3", restored.row(0).name);
        assertNull(restored.row(1));
        restored.cycle(1);
        assertEquals(EASY, restored.difficulty());
        assertNull(restored.row(0));
        restored.cycle(-1);
        assertEquals(HARD, restored.difficulty());
    }

    @Test public void pointsAfterTheScoreLimitRemainDisplayableAndRankable() {
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(NORMAL, 1, Integer.MAX_VALUE - 1, 3, 5);
        GameSimulation.Input fire = new GameSimulation.Input(false, false, false, false, true, false);
        for (int tick = 0; tick < 1500; tick++) game.tick(fire);
        assertEquals(Integer.MAX_VALUE, game.score());
        HighScores scores = new HighScores(preferences);
        scores.record(NORMAL, game.score(), game.stageNumber(), game.missionNumber());
        assertEquals("2147483647", scores.latest().scoreText);
    }

    @Test public void ignoresDamagedRowsAndZeroScores() {
        data.put("EASY", "broken;X,1,1,P;100,0,1,A;100,1,1,?;42,5,1,ACE;");
        HighScores scores = new HighScores(preferences);
        scores.record(EASY, 0, 1, 1);
        scores.openResult();
        assertEquals(HighScores.Page.TABLE, scores.page());
        assertEquals(42, scores.row(0).points);
        assertNull(scores.row(1));
        assertEquals(0, writes);
    }
}
