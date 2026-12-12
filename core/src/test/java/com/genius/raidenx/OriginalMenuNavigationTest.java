package com.genius.raidenx;

import com.genius.raidenx.OriginalMenuNavigation.Choice;
import com.genius.raidenx.OriginalMenuNavigation.Page;
import com.genius.raidenx.OriginalMenuNavigation.Quality;
import com.genius.raidenx.sim.GameSimulation.Difficulty;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class OriginalMenuNavigationTest {
    @Test
    public void resetsGraphicsOnlyWhenEnteringTheMainMenuFromTheIntro() {
        OriginalMenuNavigation menu = new OriginalMenuNavigation(Difficulty.HARD, Quality.MEDIUM, 73);
        menu.enterMainMenu();
        assertEquals(Page.MENU, menu.page());
        assertEquals(1, menu.sourceFrame());
        assertEquals(Quality.LOW, menu.quality());
        assertEquals(Difficulty.HARD, menu.difficulty());
        assertEquals(73, menu.volume());

        menu.confirmAt(3);
        menu.confirmAt(3);
        assertEquals(24, menu.sourceFrame());
        menu.confirmAt(2);
        menu.confirmAt(5);
        menu.confirmAt(3);
        menu.confirmAt(3);
        assertEquals(26, menu.sourceFrame());

        menu.enterMainMenu();
        menu.confirmAt(3);
        menu.confirmAt(3);
        assertEquals(24, menu.sourceFrame());
        assertEquals(Difficulty.HARD, menu.difficulty());
        assertEquals(73, menu.volume());
    }

    @Test
    public void highScoresSitBetweenLoadAndSettings() {
        OriginalMenuNavigation menu = new OriginalMenuNavigation();
        assertEquals(Choice.HIGH_SCORES, menu.tap(159, 294));
        assertEquals(Page.MENU, menu.page());
        menu.move(-1);
        assertEquals(1, menu.selection());
        menu.move(1);
        assertEquals(Choice.HIGH_SCORES, menu.confirm());
        menu.move(1);
        menu.confirm();
        assertEquals(Page.SETTINGS, menu.page());
        menu.back();
        assertEquals(3, menu.selection());
    }

    @Test
    public void followsAuthoredMenuFramesForKeysAndTouch() {
        OriginalMenuNavigation menu = new OriginalMenuNavigation(Difficulty.NORMAL, Quality.LOW, 80);
        menu.move(-1);
        assertEquals(1, menu.sourceFrame());
        menu.move(1);
        menu.move(1);
        menu.move(1);
        assertEquals(3, menu.sourceFrame());
        menu.confirm();
        assertEquals(6, menu.sourceFrame());

        menu.confirm();
        assertEquals(14, menu.sourceFrame());
        menu.move(1);
        assertEquals(15, menu.sourceFrame());
        menu.move(1);
        assertEquals(16, menu.sourceFrame());
        menu.confirm();
        menu.move(1);
        menu.confirm();
        assertEquals(20, menu.sourceFrame());
        menu.move(1);
        menu.confirm();
        assertEquals(Difficulty.HARD, menu.difficulty());
        assertEquals(7, menu.sourceFrame());

        menu.adjust(1);
        assertEquals(10, menu.sourceFrame());
        assertEquals(Choice.NONE, menu.tap(210, 278));
        assertEquals(29, menu.sourceFrame());
        menu.adjust(-1);
        assertEquals(78, menu.volume());
        menu.tap(154.6, 248);
        assertEquals(50, menu.volume());
        assertEquals(29, menu.sourceFrame());
        menu.tap(140, 309);
        assertEquals(10, menu.sourceFrame());
        assertEquals(80, menu.volume());

        menu.back();
        assertEquals(3, menu.sourceFrame());
        menu.tap(145, 278);
        assertEquals(Page.LOAD, menu.page());
        assertEquals(34, menu.sourceFrame());
        assertEquals(4, menu.rowAt(210, 278));
        assertEquals(34, menu.sourceFrame());
        assertEquals(Choice.LOAD_SLOT, menu.tap(210, 278));
        assertEquals(38, menu.sourceFrame());
        menu.adjust(-1);
        assertEquals(35, menu.sourceFrame());
        menu.tap(211, 309);
        assertEquals(2, menu.sourceFrame());
    }
}
