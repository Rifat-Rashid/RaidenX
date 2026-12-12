package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonValue;

/** SWF device-font glyphs shared by the score, bomb and lives text fields. */
final class HudCounterArtwork implements Disposable {
    private static final float TWIPS_PER_PIXEL = 20f;
    // Frame 368, fields 1538 and 1526. Both are right-aligned with a two-unit gutter.
    private static final float SCORE_SCALE_X = 65547f / 65536;
    private static final float SCORE_RIGHT = (1000 + 4995 * SCORE_SCALE_X) / TWIPS_PER_PIXEL;

    private final Texture atlas;
    private final TextureRegion[] tiles;
    private final float originX;
    private final float originY;
    private final float glyphWidth;
    private final float glyphHeight;
    private final Counter bombs;
    private final Counter lives;

    HudCounterArtwork(JsonValue definition) {
        atlas = new Texture(Gdx.files.internal(definition.getString("path")));
        atlas.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest);
        float density = definition.getFloat("pixels_per_unit");
        JsonValue origin = definition.require("origin_px");
        originX = origin.getFloat(0) / density;
        originY = origin.getFloat(1) / density;
        int tileWidth = definition.getInt("tile_width");
        int tileHeight = definition.getInt("tile_height");
        glyphWidth = tileWidth / density;
        glyphHeight = tileHeight / density;
        int columns = definition.getInt("columns");
        tiles = new TextureRegion[columns * (atlas.getHeight() / tileHeight)];
        for (int index = 0; index < tiles.length; index++) {
            tiles[index] = new TextureRegion(atlas, (index % columns) * tileWidth,
                    (index / columns) * tileHeight, tileWidth, tileHeight);
        }
        bombs = new Counter(definition.require("bombs"));
        lives = new Counter(definition.require("lives"));
    }

    void draw(SpriteBatch batch, float worldX, float worldTop, float scale, int bombCount, int lifeCount) {
        drawCounter(batch, bombs, worldX, worldTop, scale, bombCount);
        drawCounter(batch, lives, worldX, worldTop, scale, lifeCount);
        batch.setColor(Color.WHITE);
    }

    void drawScore(SpriteBatch batch, float worldX, float worldTop, float scale, int score) {
        String digits = Integer.toString(score);
        drawNumber(batch, worldX, worldTop, scale, SCORE_RIGHT + 2, 2, SCORE_SCALE_X, digits, Color.BLACK);
        drawNumber(batch, worldX, worldTop, scale, SCORE_RIGHT, 0, SCORE_SCALE_X, digits, Color.YELLOW);
    }

    void drawCenteredScore(SpriteBatch batch, float centerX, float centerY, float scale, String digits, Color color) {
        drawNumber(batch, centerX, centerY, scale, 2 + textWidth(digits) / 2, -12.5f, 1, digits, color);
    }

    private float textWidth(String digits) {
        float width = 0;
        for (int i = 0; i < digits.length(); i++) width += bombs.advanceTwips[digits.charAt(i) - '0'];
        return width / TWIPS_PER_PIXEL;
    }

    void drawNumber(SpriteBatch batch, float worldX, float worldTop, float scale, float right,
                    float top, float sx, String digits, Color color) {
        // Field 1533 uses the same 300-twip _sans digits. Its tile origin includes
        // the source rectangle's (-131, -40) offset and the left text gutter.
        float x = right - (textWidth(digits) + 4 - 131 / TWIPS_PER_PIXEL + originX) * sx;
        float y = top + 2 - originY + glyphHeight;
        batch.setColor(color);
        for (int i = 0; i < digits.length(); i++) {
            int digit = digits.charAt(i) - '0';
            batch.draw(tiles[bombs.firstTile + digit], worldX + x * scale, worldTop - y * scale,
                    glyphWidth * scale * sx, glyphHeight * scale);
            x += bombs.advanceTwips[digit] * sx / TWIPS_PER_PIXEL;
        }
        batch.setColor(Color.WHITE);
    }

    private void drawCounter(SpriteBatch batch, Counter counter, float worldX, float worldTop, float scale, int value) {
        String digits = Integer.toString(Math.max(0, value));
        batch.setColor(Color.BLACK);
        drawGlyph(batch, counter.shadowXTile, counter.shadowX, 1, worldX, worldTop, scale);
        drawDigits(batch, counter, counter.shadowNumber, digits, worldX, worldTop, scale);
        batch.setColor(Color.GREEN);
        drawGlyph(batch, counter.xTile, counter.x, 1, worldX, worldTop, scale);
        drawDigits(batch, counter, counter.number, digits, worldX, worldTop, scale);
    }

    private void drawDigits(SpriteBatch batch, Counter counter, float[] position, String digits,
                            float worldX, float worldTop, float scale) {
        float offset = 0;
        for (int index = 0; index < digits.length(); index++) {
            int digit = digits.charAt(index) - '0';
            drawGlyph(batch, counter.firstTile + digit, position, counter.scaleX,
                    worldX + offset * scale, worldTop, scale);
            offset += counter.advanceTwips[digit] * counter.scaleX / TWIPS_PER_PIXEL;
        }
    }

    private void drawGlyph(SpriteBatch batch, int tile, float[] placement, float horizontalScale,
                           float worldX, float worldTop, float scale) {
        float left = worldX + (placement[0] / TWIPS_PER_PIXEL - originX * horizontalScale) * scale;
        float bottom = worldTop - (placement[1] / TWIPS_PER_PIXEL - originY + glyphHeight) * scale;
        batch.draw(tiles[tile], left, bottom, glyphWidth * horizontalScale * scale, glyphHeight * scale);
    }

    @Override
    public void dispose() {
        atlas.dispose();
    }

    private static final class Counter {
        final int firstTile;
        final int xTile;
        final int shadowXTile;
        final float[] advanceTwips;
        final float[] number;
        final float[] shadowNumber;
        final float[] x;
        final float[] shadowX;
        final float scaleX;

        Counter(JsonValue value) {
            firstTile = value.getInt("first_tile");
            xTile = value.getInt("x_tile");
            shadowXTile = value.getInt("shadow_x_tile");
            advanceTwips = value.require("advance_twips").asFloatArray();
            number = value.require("number_twips").asFloatArray();
            shadowNumber = value.require("shadow_number_twips").asFloatArray();
            x = value.require("x_twips").asFloatArray();
            shadowX = value.require("shadow_x_twips").asFloatArray();
            scaleX = value.getFloat("scale_x", 1);
        }
    }
}
