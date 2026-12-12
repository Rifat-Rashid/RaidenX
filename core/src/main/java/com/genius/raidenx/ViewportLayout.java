package com.genius.raidenx;

import com.badlogic.gdx.math.Rectangle;
import com.genius.raidenx.sim.GameSimulation;

final class ViewportLayout {
    static final float WORLD_WIDTH = GameSimulation.WIDTH;
    static final float WORLD_HEIGHT = GameSimulation.HEIGHT;

    final Rectangle menu = new Rectangle();
    final Rectangle menuCredit = new Rectangle();
    final Rectangle stage = new Rectangle();
    final Rectangle pause = new Rectangle();
    final Rectangle fire = new Rectangle();
    final Rectangle bomb = new Rectangle();
    private final Rectangle playArea = new Rectangle();
    private int safeTop;
    private int displayHeight;
    private int gestureLeft, gestureRight, gestureBottom;

    boolean setGestureInsets(int left, int right, int bottom) {
        if (left == gestureLeft && right == gestureRight && bottom == gestureBottom) return false;
        gestureLeft = left;
        gestureRight = right;
        gestureBottom = bottom;
        return true;
    }

    float scale;
    float padX;
    float padY;
    float padRadius;
    float controlsTop;
    float unit;

    void resize(int width, int height, float density, boolean touch,
                int left, int top, int right, int bottom) {
        float safeWidth = Math.max(1, width - left - right);
        float safeHeight = Math.max(1, height - top - bottom);
        safeTop = top;
        displayHeight = height;
        unit = touch ? Math.max(1, density) : Math.max(0.65f, Math.min(width, height) / 450f);
        fit(menu, left, top, safeWidth, safeHeight);
        Rectangle credit = MenuButtonArtwork.CREDIT_HIT;
        float menuScale = menu.width / WORLD_WIDTH;
        float padding = 6 * unit;
        menuCredit.set(Math.max(left + padding, gestureLeft),
                height - Math.max(bottom, gestureBottom) - padding - credit.height * menuScale,
                credit.width * menuScale, credit.height * menuScale);
        if (!touch) {
            playArea.set(menu);
            fitSaveStageAboveKeyboard(height, 0);
            return;
        }

        float controlHeight = Math.min(safeHeight * 0.31f, Math.max(104 * unit, safeHeight * 0.22f));
        float headerHeight = Math.min(54 * unit, safeHeight * 0.13f);
        controlsTop = top + safeHeight - controlHeight;
        float arena = Math.max(1, safeHeight - headerHeight - controlHeight);
        fit(playArea, left, top + headerHeight, safeWidth, arena);
        fitSaveStageAboveKeyboard(height, 0);

        float pauseSize = Math.min(48 * unit, headerHeight);
        // Only move controls that would compete with Android Back or Home. Scenery stays edge to edge.
        pause.set(width - Math.max(right + 8 * unit, gestureRight) - pauseSize, top, pauseSize, pauseSize);
        controlHeight = Math.min(controlHeight, Math.max(1, height - gestureBottom - controlsTop));
        padX = left + safeWidth * 0.22f;
        padY = controlsTop + controlHeight * 0.5f;
        padRadius = Math.min(safeWidth * 0.15f, controlHeight * 0.36f);
        padX = Math.max(padX, gestureLeft + 1 + padRadius * 1.15f);
        float fireRadius = Math.min(safeWidth * 0.105f, controlHeight * 0.24f);
        float bombRadius = Math.min(safeWidth * 0.084f, controlHeight * 0.19f);
        float fireX = Math.min(left + safeWidth * 0.83f, width - gestureRight - 1 - fireRadius);
        centered(fire, fireX, controlsTop + controlHeight * 0.45f, fireRadius);
        centered(bomb, fireX - safeWidth * 0.22f, controlsTop + controlHeight * 0.62f, bombRadius);
    }

    // The original stage is the coordinate reference. The controls float over the extra scenery.
    float flightTop() { return -playArea.y * WORLD_WIDTH / playArea.width; }
    float flightBottom() { return (displayHeight - playArea.y) * WORLD_WIDTH / playArea.width; }

    float scoreButtonY() {
        return stage.y + 403 * scale < displayHeight ? 379 : 155;
    }

    void fitSaveStageAboveKeyboard(int height, int keyboardInset) {
        stage.set(playArea);
        if (keyboardInset > 0) {
            float bottom = Math.max(safeTop + 2, height - keyboardInset - 8 * unit);
            float availableHeight = bottom - safeTop;
            if (stage.height > availableHeight) fit(stage, playArea.x, safeTop, playArea.width, availableHeight);
            stage.y = Math.min(stage.y, (float) Math.floor(bottom - stage.height));
        }
        scale = stage.width / WORLD_WIDTH;
    }

    private static void fit(Rectangle result, float x, float y, float width, float height) {
        float scale = Math.min(width / WORLD_WIDTH, height / WORLD_HEIGHT);
        float playWidth = (float) Math.floor(WORLD_WIDTH * scale);
        float playHeight = playWidth * WORLD_HEIGHT / WORLD_WIDTH;
        result.set((float) Math.floor(x + (width - playWidth) / 2),
                (float) Math.floor(y + (height - playHeight) / 2), playWidth, playHeight);
    }

    private static void centered(Rectangle target, float x, float y, float radius) {
        target.set(x - radius, y - radius, radius * 2, radius * 2);
    }
}
