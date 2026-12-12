package com.genius.raidenx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.badlogic.gdx.math.Rectangle;
import org.junit.Test;

public final class ViewportLayoutTest {
    @Test
    public void menuCreditFollowsBottomLeftSafeCornerOutsideOriginalStage() {
        ViewportLayout layout = new ViewportLayout();
        layout.setGestureInsets(58, 0, 88);
        for (int height : new int[]{1920, 2400, 2640}) {
            layout.resize(1080, height, 3, true, 0, 82, 0, 24);
            Rectangle credit = layout.menuCredit;
            assertEquals(58, credit.x, .01f);
            assertEquals(height - 88 - 18, credit.y + credit.height, .01f);
            assertTrue(credit.y > layout.menu.y + layout.menu.height);
            assertTrue(credit.x + credit.width <= 1080);
        }
    }

    @Test
    public void portraitProfilesFitOriginalCoordinatesAndKeepTouchControlsOutside() {
        verifyPortrait(1080, 1920, 3, 64, 32);
        verifyPortrait(1080, 2400, 2.625f, 85, 30);
        verifyPortrait(1600, 2560, 2, 0, 36);
    }

    @Test
    public void gestureNavigationMovesOnlyControlsAndLeavesTheStageFullWidth() {
        ViewportLayout layout = new ViewportLayout();
        layout.resize(1080, 2400, 2.625f, true, 0, 85, 0, 0);
        Rectangle stage = new Rectangle(layout.stage);
        Rectangle menu = new Rectangle(layout.menu);
        layout.setGestureInsets(99, 122, 149);
        layout.resize(1080, 2400, 2.625f, true, 0, 85, 0, 0);
        assertEquals(stage, layout.stage);
        assertEquals(menu, layout.menu);
        assertTrue(layout.padX - layout.padRadius * 1.15f >= 99);
        assertTrue(layout.padY + layout.padRadius * 1.15f <= 2400 - 149);
        assertTrue(layout.fire.x + layout.fire.width <= 1080 - 122);
        assertTrue(layout.pause.x + layout.pause.width <= 1080 - 122);
        assertTrue(layout.bomb.x + layout.bomb.width < layout.fire.x);
        assertTrue(layout.bomb.y + layout.bomb.height <= 2400 - 149);
    }

    @Test
    public void flightExtendsToBothScreenEdgesIndependentOfTheKeyboardAndControlStrip() {
        ViewportLayout layout = new ViewportLayout();
        for (int height : new int[]{1920, 2400, 2640}) {
            layout.resize(1080, height, 2.625f, true, 0, 132, 0, 56);
            float top = layout.flightTop();
            float bottom = layout.flightBottom();
            assertTrue(top < 0 && bottom > 350);
            assertEquals(0, layout.stage.y + top * layout.scale, 0.001f);
            assertEquals(height, layout.stage.y + bottom * layout.scale, 0.001f);
            layout.fitSaveStageAboveKeyboard(height, 1050);
            assertEquals(top, layout.flightTop(), 0);
            assertEquals(bottom, layout.flightBottom(), 0);
        }
    }

    @Test
    public void portraitPixel8FillsThePlayfieldWidth() {
        ViewportLayout layout = new ViewportLayout();
        layout.resize(1080, 2400, 2.625f, true, 0, 85, 0, 30);
        assertEquals(1080, layout.stage.width, 0.001f);
        assertEquals(1260, layout.stage.height, 0.001f);
        assertEquals(3.6f, layout.scale, 0.001f);
    }

    @Test
    public void desktopReferenceCanRenderAtTwoPixelsPerStageUnit() {
        ViewportLayout layout = new ViewportLayout();
        layout.resize(600, 700, 1, false, 0, 0, 0, 0);
        assertEquals(2, layout.scale, 0.001f);
        assertEquals(0, layout.stage.x, 0.001f);
        assertEquals(0, layout.stage.y, 0.001f);
    }

    @Test
    public void saveScreenFitsAboveTheKeyboardAndRestoresThePlayfield() {
        ViewportLayout layout = new ViewportLayout();
        layout.resize(1080, 2400, 2.625f, true, 0, 85, 0, 30);
        Rectangle fullWidth = new Rectangle(layout.stage);
        layout.fitSaveStageAboveKeyboard(2400, 960);
        assertEquals(fullWidth.width, layout.stage.width, 0.001f);
        assertTrue(layout.stage.y + layout.stage.height <= 1440);
        layout.fitSaveStageAboveKeyboard(2400, 0);
        assertEquals(fullWidth, layout.stage);

        layout.resize(1080, 1920, 2.625f, true, 0, 85, 0, 30);
        Rectangle shortWindow = new Rectangle(layout.stage);
        layout.fitSaveStageAboveKeyboard(1920, 900);
        assertTrue(layout.stage.width < shortWindow.width);
        assertTrue(layout.stage.y >= 85 && layout.stage.y + layout.stage.height <= 1020);
        assertEquals(300 * layout.scale, layout.stage.width, 0.001f);
        assertEquals(350 * layout.scale, layout.stage.height, 0.001f);
        layout.fitSaveStageAboveKeyboard(1920, 0);
        assertEquals(shortWindow, layout.stage);
    }

    private static void verifyPortrait(int width, int height, float density, int top, int bottom) {
        ViewportLayout layout = new ViewportLayout();
        layout.resize(width, height, density, true, 0, top, 0, bottom);
        assertEquals(layout.scale * 300, layout.stage.width, 0.001f);
        assertEquals(layout.scale * 350, layout.stage.height, 0.001f);
        assertTrue(layout.stage.x >= 0 && layout.stage.x + layout.stage.width <= width);
        assertTrue(layout.stage.y >= top && layout.stage.y + layout.stage.height <= layout.controlsTop);
        assertTrue(layout.pause.y >= top && layout.pause.y + layout.pause.height <= layout.stage.y);
        assertTrue(layout.padY - layout.padRadius >= layout.controlsTop);
        assertTrue(layout.fire.y >= layout.controlsTop && layout.fire.y + layout.fire.height <= height - bottom);
        assertTrue(layout.bomb.y >= layout.controlsTop && layout.bomb.y + layout.bomb.height <= height - bottom);
        assertTrue(layout.fire.width / density >= 48);
        assertTrue(layout.bomb.width / density >= 48);
        assertTrue(layout.bomb.x + layout.bomb.width < layout.fire.x);
    }
}
