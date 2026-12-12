package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Disposable;

/** Uses the menu's registered 300 by 350 coordinates for both drawing and input. */
final class ScoreArtwork implements Disposable {
    private enum Label { NEW_GAME, LOAD_GAME, HIGH_SCORES, SETTING, BACK, NEW_RECORD,
        ENTER_NAME, SAVE, SKIP, EASY, NORMAL, HARD, ADD_NAME }
    private static final Label[] MAIN = {Label.NEW_GAME, Label.LOAD_GAME, Label.HIGH_SCORES, Label.SETTING};
    private static final int[] CENTERS = {158, 161, 170, 148};
    private static final String[] RANKS = {"1","2","3","4","5","6","7","8","9","10"};
    private static final Color LIME = Color.valueOf("A5FF3B");
    private static final Color GOLD = Color.valueOf("FFCC31");
    private static final Color EMPTY = Color.valueOf("8794A3");
    private static final Color SHADE = new Color(0.01f, 0.015f, 0.055f, 0.75f);
    private static final Color STRIPE = new Color(0.55f, 0.72f, 1f, 0.09f);
    private static final Color SELECTED = new Color(1f, 0.64f, 0, 0.27f);
    private final Texture sheet = new Texture(Gdx.files.internal("gfx/score-labels.png"));
    private final TextureRegion[] labels;
    private final Texture white;
    private final SpriteBatch batch;
    private final HighScores scores;
    private final HudCounterArtwork hud;
    private Rectangle area;
    private float scale;
    private float height;
    private final Color flash = new Color();

    ScoreArtwork(SpriteBatch batch, Texture white, HighScores scores, HudCounterArtwork hud) {
        this.batch = batch;
        this.white = white;
        this.scores = scores;
        this.hud = hud;
        sheet.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
        labels = new TextureRegion[Label.values().length];
        for (int i = 0; i < labels.length; i++) labels[i] = new TextureRegion(sheet, 0, i * 128, 640, 128);
    }

    private void origin(Rectangle bounds, float screenHeight) {
        area = bounds;
        scale = bounds.width / 300f;
        height = screenHeight;
    }

    private void box(float x, float y, float w, float h, Color color) {
        batch.setColor(color);
        batch.draw(white, area.x + x * scale, height - area.y - (y + h) * scale, w * scale, h * scale);
        batch.setColor(Color.WHITE);
    }

    private void label(Label key, float cx, float cy, float size, Color color) {
        float w = size * scale;
        float h = w * 0.20f;
        float x = area.x + cx * scale - w / 2;
        float y = height - area.y - cy * scale - h / 2;
        TextureRegion region = labels[key.ordinal()];
        batch.setColor(Color.BLACK);
        batch.draw(region, x + scale, y - scale * 1.6f, w, h);
        batch.setColor(color);
        batch.draw(region, x, y, w, h);
        batch.setColor(Color.WHITE);
    }

    void main(MenuArtwork menu, MenuDetailsArtwork details, Rectangle bounds, float screenHeight,
              float time, int selected) {
        origin(bounds, screenHeight);
        for (int i = 0; i < MAIN.length; i++) {
            float cy = 239 + i * 27;
            label(MAIN[i], CENTERS[i], cy, 161, i == selected ? Color.YELLOW : Color.WHITE);
        }
        // The cursor and its glint are the original frame-1 star, translated to the selected row.
        float y = 237 + selected * 27;
        batch.draw(menu.options[1].texture, area.x + 70.9f * scale, height - area.y - (y + 19.5f) * scale,
                31 * scale, 39 * scale, 0, 0, 62, 78, false, false);
        MenuArtwork.OptionFrame glint = details.glintAt(time);
        if (glint != null) {
            batch.draw(glint.texture, area.x + (83.1f - glint.pivotX) * scale,
                    height - area.y - (y - glint.pivotY + glint.height) * scale,
                    glint.width * scale, glint.height * scale);
        }
    }

    void result(ViewportLayout layout, float screenHeight, float time) {
        origin(layout.stage, screenHeight);
        float y = layout.scoreButtonY();
        if (y == 155) {
            box(28, 145, 98, 19, Color.BLACK);
            label(Label.HIGH_SCORES, 77, y, 105, Color.YELLOW);
        } else {
            label(scores.latest() == null ? Label.HIGH_SCORES : Label.ADD_NAME, 150, y, 193, pulse(time));
            if (scores.newRecord()) label(Label.NEW_RECORD, 150, y + 28, 122, GOLD);
        }
    }

    private Color pulse(float seconds) {
        return flash.set(GOLD).lerp(Color.YELLOW, 0.5f + 0.5f * (float) Math.sin(seconds * 6));
    }

    void overlay(ViewportLayout layout, MenuDetailsArtwork details, float screenHeight, float time) {
        boolean editing = scores.page() == HighScores.Page.NAME;
        origin(editing ? layout.stage : layout.menu, screenHeight);
        batch.setColor(SHADE);
        batch.draw(white, 0, 0, Gdx.graphics.getWidth(), height);
        batch.setColor(Color.WHITE);
        if (editing) {
            label(scores.newRecord() ? Label.NEW_RECORD : Label.HIGH_SCORES, 150, 98, 219, pulse(time));
            hud.drawCenteredScore(batch, area.x + 150 * scale, height - area.y - 133 * scale,
                    1.4f * scale, scores.latest().scoreText, Color.WHITE);
            label(Label.ENTER_NAME, 150, 161, 145, LIME);
            String typed = scores.draft();
            for (int i = 0; i < HighScores.NAME_LIMIT; i++) {
                int x = 94 + i * 28;
                box(x - 12, 178, 24, 29, i == typed.length() ? SELECTED : STRIPE);
                box(x - 11, 205, 22, 1, i == typed.length() ? Color.YELLOW : GOLD);
                if (i < typed.length()) details.scoreText(batch, area, height, typed.substring(i, i + 1),
                        x, 191, 1.35f, 22, Color.YELLOW);
            }
            label(Label.SKIP, 94, 235, 141, Color.WHITE);
            label(Label.SAVE, 206, 235, 141, Color.YELLOW);
            return;
        }

        label(Label.HIGH_SCORES, 150, 19, 216, Color.YELLOW);
        label(Label.valueOf(scores.difficulty().name()), 150, 54, 139, Color.WHITE);
        for (int i = 0; i < 8; i++) {
            box(71 + i, 53 - i, 2, 2 + 2 * i, Color.YELLOW);
            box(227 - i, 53 - i, 2, 2 + 2 * i, Color.YELLOW);
        }
        for (int i = 0; i < 4; i++) cell(details, HEADERS[i], i, 82, 0.76f, LIME);
        box(12, 92, 276, 0.8f, GOLD);
        for (int i = 0; i < HighScores.LIMIT; i++) {
            int y = 103 + i * 21;
            HighScores.Entry entry = scores.row(i);
            boolean current = entry != null && entry == scores.latest();
            if (current || i % 2 == 0) box(12, y - 10, 276, 20, current ? SELECTED : STRIPE);
            Color ink = current ? pulse(time) : entry == null ? EMPTY : Color.WHITE;
            cell(details, RANKS[i], 0, y, 0.9f, current || i == 0 ? GOLD : ink);
            cell(details, entry == null ? "---" : entry.name, 1, y, 0.95f, ink);
            if (entry == null) cell(details, "-", 2, y, 0.95f, ink);
            else hud.drawCenteredScore(batch, area.x + COLUMNS[2] * scale, height - area.y - y * scale,
                    scale, entry.scoreText, ink);
            cell(details, entry == null ? "-" : entry.stageText, 3, y, 0.92f, ink);
        }
        box(12, 303, 276, 0.8f, GOLD);
        label(Label.BACK, 150, 326, 158, Color.YELLOW);
    }

    private void cell(MenuDetailsArtwork details, String value, int col, int y, float size, Color color) {
        details.scoreText(batch, area, height, value, COLUMNS[col], y, size, WIDTHS[col], color);
    }

    private static final String[] HEADERS = {"RANK", "NAME", "SCORE", "STAGE"};
    private static final int[] COLUMNS = {34, 91, 184, 262};
    private static final int[] WIDTHS = {40, 69, 101, 50};

    @Override public void dispose() { sheet.dispose(); }
}
