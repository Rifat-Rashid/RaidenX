package com.genius.raidenx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.badlogic.gdx.Application;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input.Keys;
import com.badlogic.gdx.math.Rectangle;
import com.genius.raidenx.sim.GameSimulation;
import java.lang.reflect.Proxy;
import org.junit.Before;
import org.junit.Test;

public final class GameInputTest {
    private final RaidenXGame game = new RaidenXGame(true);
    private final ViewportLayout layout = game.viewport();
    private final GameInput input = new GameInput(game, layout);

    @Before
    public void enterRunWithoutGraphics() throws ReflectiveOperationException {
        layout.resize(1080, 2400, 2.625f, true, 32, 85, 32, 64);
        var screen = RaidenXGame.class.getDeclaredField("screen");
        screen.setAccessible(true);
        screen.set(game, RaidenXGame.Screen.RUN);
        var processor = RaidenXGame.class.getDeclaredField("input");
        processor.setAccessible(true);
        processor.set(game, input);
        game.session().startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 2, 0, 3, 15);
    }

    @Test
    public void reversingWhileFiringTakesEffectBeforeTheOldArrowIsReleased() {
        GameSimulation session = game.session();
        input.keyDown(Keys.Z);
        input.keyDown(Keys.UP);
        input.keyDown(Keys.RIGHT);
        session.tick(input.sample());
        double y = session.shipY();
        double x = session.shipX();
        input.keyDown(Keys.DOWN);
        input.keyDown(Keys.UP); // Repeat of the older key.
        session.tick(input.sample());
        assertEquals(y + 5, session.shipY(), 0);
        assertEquals(x + 5, session.shipX(), 0);
        assertTrue(input.isFiring());
        input.keyDown(Keys.LEFT);
        input.keyUp(Keys.DOWN);
        session.tick(input.sample());
        assertEquals(y, session.shipY(), 0);
        assertEquals(x, session.shipX(), 0);
        input.keyUp(Keys.RIGHT);
        assertTrue(input.sample().left());
        input.clear();
        assertFalse(input.sample().up());
        assertFalse(input.sample().left());
    }

    @Test
    public void sweepingSidewaysWhileFiringKeepsTheSameDownwardDeflection() {
        int y = Math.round(layout.padY + layout.padRadius * 0.28f);
        int right = Math.round(layout.padX + layout.padRadius * 0.93f);
        assertTrue(input.touchDown(Math.round(layout.padX), y, 0, 0));
        press(layout.fire, 1);
        assertTrue(input.sample().down());
        assertTrue(input.touchDragged(right, y, 0));
        GameSimulation.Input diagonal = input.sample();
        assertTrue(diagonal.down() && diagonal.right() && diagonal.fire());
        assertTrue(input.touchDragged(right, Math.round(layout.padY), 0));
        assertFalse(input.sample().down());
        assertTrue(input.sample().right());
    }

    @Test
    public void heldBombRequestsOnceWhileSteeringAndFireContinue() {
        steerRight(6);
        press(layout.fire, 2);
        press(layout.bomb, 4);
        GameSimulation.Input first = input.sample();
        assertTrue(first.right() && first.fire() && first.bomb());
        assertTrue(input.isBombing());
        GameSimulation.Input held = input.sample();
        assertTrue(held.right() && held.fire());
        assertFalse(held.bomb());

        assertTrue(input.touchUp(0, 0, 4, 0));
        assertFalse(input.isBombing());
        press(layout.bomb, 4);
        assertTrue(input.touchUp(0, 0, 4, 0));
        assertTrue(input.sample().bomb());
        assertFalse(input.sample().bomb());
        assertTrue(input.touchUp(0, 0, 2, 0));
        assertFalse(input.isFiring());
        assertTrue(input.sample().right());
    }

    @Test
    public void launchKeepsHeldFireAndSteeringButNeedsAFreshBombTap() {
        GameSimulation session = game.session();
        session.start(GameSimulation.Difficulty.NORMAL);
        steerRight(0);
        press(layout.fire, 1);
        press(layout.bomb, 2);
        for (int i = 0; i < 217; i++) session.tick(input.sample());
        assertTrue(session.controlsEnabled());
        session.tick(input.sample());
        assertEquals(155, session.shipX(), 0.001);
        assertTrue(session.events().contains(GameSimulation.Event.FIRE));
        session.tick(input.sample());
        assertEquals(3, session.bombs());

        assertTrue(input.touchUp(0, 0, 2, 0));
        press(layout.bomb, 2);
        assertTrue(input.touchUp(0, 0, 2, 0));
        session.tick(input.sample());
        assertEquals(3, session.bombs());
        session.tick(input.sample());
        assertEquals(2, session.bombs());
    }

    @Test
    public void duplicateDownAndDragAcrossBombCannotAcquireAnotherControl() {
        press(layout.fire, 3);
        int x = centerX(layout.bomb);
        int y = centerY(layout.bomb);
        assertFalse(input.touchDown(x, y, 3, 0));
        assertTrue(input.touchDragged(x, y, 3));
        assertTrue(input.touchUp(x, y, 3, 0));
        assertFalse(input.isBombing());
        GameSimulation.Input tap = input.sample();
        assertTrue(tap.fire());
        assertFalse(tap.bomb());
        assertFalse(input.sample().fire());
    }

    @Test
    public void touchesOnStageInGestureInsetsAndOutsideRoundButtonsStayUnclaimed() {
        assertFalse(input.touchDown(centerX(layout.stage), centerY(layout.stage), 0, 0));
        assertFalse(input.touchDown(0, Math.round(layout.padY), 1, 0));
        assertFalse(input.touchDown(centerX(layout.bomb), 2399, 2, 0));
        assertFalse(input.touchDown(Math.round(layout.bomb.x), Math.round(layout.bomb.y), 3, 0));
        assertFalse(input.touchDragged(centerX(layout.bomb), centerY(layout.bomb), 3));
        assertFalse(input.sample().bomb());
    }

    @Test
    public void androidCancellationDropsTheWholeGestureIncludingPauseAndUnsampledTaps() {
        steerRight(0);
        press(layout.fire, 1);
        press(layout.bomb, 2);
        press(layout.pause, 3);
        Application previous = Gdx.app;
        try {
            Gdx.app = (Application) Proxy.newProxyInstance(Application.class.getClassLoader(),
                    new Class<?>[] { Application.class }, (proxy, method, args) -> Application.ApplicationType.Android);
            assertTrue(input.touchCancelled(0, 0, 0, 0));
        } finally {
            Gdx.app = previous;
        }
        assertFalse(input.isPressing(RaidenXGame.Action.PAUSE));
        assertFalse(input.touchUp(centerX(layout.pause), centerY(layout.pause), 3, 0));
        assertFalse(input.touchDragged(0, 0, 0));
        GameSimulation.Input cleared = input.sample();
        assertFalse(cleared.right() || cleared.fire() || cleared.bomb());
    }

    @Test
    public void keyboardBombStillRepeatsAndScreenChangeDropsPendingTouches() {
        assertTrue(input.keyDown(Keys.X));
        assertTrue(input.sample().bomb());
        assertTrue(input.sample().bomb());
        assertTrue(input.keyUp(Keys.X));
        assertFalse(input.sample().bomb());

        steerRight(0);
        press(layout.fire, 1);
        press(layout.bomb, 2);
        input.clearForScreenChange();
        GameSimulation.Input cleared = input.sample();
        assertFalse(cleared.right() || cleared.fire() || cleared.bomb());
    }

    private void steerRight(int pointer) {
        assertTrue(input.touchDown(Math.round(layout.padX + layout.padRadius * 0.7f),
                Math.round(layout.padY), pointer, 0));
    }

    private void press(Rectangle bounds, int pointer) {
        assertTrue(input.touchDown(centerX(bounds), centerY(bounds), pointer, 0));
    }

    private static int centerX(Rectangle bounds) {
        return Math.round(bounds.x + bounds.width / 2);
    }

    private static int centerY(Rectangle bounds) {
        return Math.round(bounds.y + bounds.height / 2);
    }
}
