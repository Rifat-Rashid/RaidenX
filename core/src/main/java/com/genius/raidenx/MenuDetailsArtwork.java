package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

final class MenuDetailsArtwork implements Disposable {
    enum Selector { MAIN, PAUSE, SAVE }

    private final Texture font;
    private final Bank smallFont;
    private final Texture headings;
    private final TextureRegion[] stageHeadings = new TextureRegion[8];
    private final float[] headingRect;
    private final MenuArtwork.OptionFrame[] glintFrames;
    private final float[][][] glintOrigins;
    private final int[] glintStarts;
    private final int[] glintStates;
    private final int glintDuration;
    final Field[] load;
    final Field[] save;
    final Field[] information;
    final Field[] results;
    final Field[] ranking;
    final Field[] initials;
    final Field endingBonus;

    MenuDetailsArtwork() {
        JsonValue manifest = new JsonReader().parse(Gdx.files.internal("menu-detail-manifest.json"));
        JsonValue glyphs = manifest.require("fonts");
        font = texture(glyphs.getString("path"));
        Bank loadFont = new Bank(glyphs, "load", 0);
        smallFont = new Bank(glyphs, "small", 1);
        Bank infoFont = new Bank(glyphs, "information", 2);
        Bank initialsFont = new Bank(glyphs, "initials", 3);
        Bank endingFont = new Bank(glyphs, "ending", 4);
        JsonValue fields = manifest.require("fields");
        load = fields(fields.require("load"), loadFont, Horizontal.LEFT);
        save = fields(fields.require("save"), smallFont, Horizontal.LEFT);
        information = fields(fields.require("information"), infoFont, Horizontal.LEFT);
        results = fields(fields.require("results"), smallFont, Horizontal.RIGHT);
        ranking = fields(fields.require("ranking"), smallFont, Horizontal.RIGHT);
        initials = fields(fields.require("initials"), initialsFont, Horizontal.CENTER);
        endingBonus = field(fields.require("ending_bonus"), endingFont, Horizontal.CENTER);

        JsonValue heading = manifest.require("headings");
        headings = texture(heading.getString("path"));
        headingRect = heading.require("rect").asFloatArray();
        int rows = headings.getHeight() / stageHeadings.length;
        for (int i = 0; i < stageHeadings.length; i++) {
            stageHeadings[i] = new TextureRegion(headings, 0, i * rows, headings.getWidth(), rows);
        }
        JsonValue glint = manifest.require("glint");
        JsonValue definitions = glint.require("frames");
        glintFrames = new MenuArtwork.OptionFrame[definitions.size];
        int frame = 0;
        for (JsonValue definition : definitions) {
            if (!definition.isNull()) glintFrames[frame] = new MenuArtwork.OptionFrame(definition);
            frame++;
        }
        glintStarts = glint.require("starts").asIntArray();
        glintStates = glint.require("map").asIntArray();
        glintDuration = glint.getInt("duration");
        JsonValue origins = glint.require("origins");
        glintOrigins = new float[][][] {
                readGlintOrigins(origins.require("main")),
                readGlintOrigins(origins.require("pause")),
                readGlintOrigins(origins.require("save")),
        };
    }

    void scoreText(SpriteBatch batch, Rectangle area, float height, String value, float centerX, float centerY,
                   float size, float maxWidth, Color color) {
        float width = 0;
        for (int i = 0; i < value.length(); i++) width += smallFont.advances[smallFont.characters.indexOf(value.charAt(i))];
        float scale = area.width / 300f;
        float sx = Math.min(size, maxWidth / Math.max(1, width)) * scale;
        float sy = size * scale;
        float x = area.x + centerX * scale - (width / 2 + 2) * sx;
        float y = height - area.y - centerY * scale - (smallFont.size - 11) * sy;
        batch.setColor(color);
        for (int i = 0; i < value.length(); i++) {
            int index = smallFont.characters.indexOf(value.charAt(i));
            batch.draw(smallFont.tiles[index], x, y, smallFont.size * sx, smallFont.size * sy);
            x += smallFont.advances[index] * sx;
        }
        batch.setColor(Color.WHITE);
    }

    void drawHeading(SpriteBatch batch, Rectangle area, float scale, float height, int stage) {
        batch.setColor(Color.WHITE);
        batch.draw(stageHeadings[stage - 1], area.x + headingRect[0] * scale,
                height - area.y - (headingRect[1] + headingRect[3]) * scale,
                headingRect[2] * scale, headingRect[3] * scale);
    }

    MenuArtwork.OptionFrame glintAt(float time) {
        int authoredFrame = (int) (time * 60) % glintDuration + 1;
        int interval = glintStarts.length - 1;
        while (authoredFrame < glintStarts[interval]) interval--;
        return glintFrames[glintStates[interval]];
    }

    float[] glintOrigin(Selector selector, int sourceFrame) {
        float[][] frames = glintOrigins[selector.ordinal()];
        return sourceFrame < frames.length ? frames[sourceFrame] : null;
    }

    private static float[][] readGlintOrigins(JsonValue definitions) {
        float[][] positions = new float[Integer.parseInt(definitions.get(definitions.size - 1).name) + 1][];
        for (JsonValue value : definitions) {
            positions[Integer.parseInt(value.name)] = value.asFloatArray();
        }
        return positions;
    }

    private Field[] fields(JsonValue definitions, Bank bank, Horizontal alignment) {
        Field[] result = new Field[definitions.size];
        int i = 0;
        for (JsonValue definition : definitions) {
            result[i++] = field(definition, bank, alignment);
        }
        return result;
    }

    private static Field field(JsonValue definition, Bank bank, Horizontal alignment) {
        JsonValue shadow = definition.get("shadow");
        return new Field(definition.require("ink").asFloatArray(),
                shadow == null ? null : shadow.asFloatArray(), bank, alignment);
    }

    @Override
    public void dispose() {
        font.dispose();
        headings.dispose();
        for (MenuArtwork.OptionFrame frame : glintFrames) {
            if (frame != null) frame.texture.dispose();
        }
    }

    private static Texture texture(String path) {
        Texture texture = new Texture(Gdx.files.internal(path));
        texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
        return texture;
    }

    private enum Horizontal { LEFT, CENTER, RIGHT }

    static final class Field {
        private final float[] ink;
        private final float[] shadow;
        private final Bank bank;
        private final Horizontal alignment;

        Field(float[] ink, float[] shadow, Bank bank, Horizontal alignment) {
            this.ink = ink;
            this.shadow = shadow;
            this.bank = bank;
            this.alignment = alignment;
        }

        void drawScore(SpriteBatch batch, HudCounterArtwork hud, Rectangle area, float scale,
                       float height, String value) {
            // Ranking field 1826 has its own right edge and no shadow.
            hud.drawNumber(batch, area.x, height - area.y, scale, ink[0], ink[1], ink[2], value, Color.YELLOW);
        }

        void draw(SpriteBatch batch, Rectangle area, float scale, float height, String value, Color color) {
            if (shadow != null) drawText(batch, area, scale, height, value, Color.BLACK, shadow);
            drawText(batch, area, scale, height, value, color, ink);
            batch.setColor(Color.WHITE);
        }

        private void drawText(SpriteBatch batch, Rectangle area, float scale, float height, String value,
                              Color color, float[] position) {
            float xScale = position[2] * scale;
            float yScale = position[3] * scale;
            float x = area.x + position[0] * scale;
            if (alignment != Horizontal.LEFT) {
                float width = 0;
                for (int i = 0; i < value.length(); i++) {
                    int letter = bank.characters.indexOf(value.charAt(i));
                    if (letter >= 0) width += bank.advances[letter];
                }
                // The source text field has a two-unit inset on each edge.
                x -= (alignment == Horizontal.RIGHT ? width + 4 : width / 2 + 2) * xScale;
            }
            float size = bank.size;
            float y = height - area.y - position[1] * scale - size * yScale;
            batch.setColor(color);
            for (int i = 0; i < value.length(); i++) {
                int letter = bank.characters.indexOf(value.charAt(i));
                if (letter >= 0) {
                    batch.draw(bank.tiles[letter], x, y, size * xScale, size * yScale);
                    x += bank.advances[letter] * xScale;
                }
            }
        }
    }

    private final class Bank {
        final String characters;
        final TextureRegion[] tiles;
        final float[] advances;
        final float size;

        Bank(JsonValue data, String name, int index) {
            characters = data.getString("glyphs");
            advances = data.require("banks").require(name).asFloatArray();
            int tileSize = data.getInt("tile");
            int columns = data.getInt("columns");
            size = tileSize / data.getFloat("scale");
            tiles = new TextureRegion[characters.length()];
            for (int i = 0; i < tiles.length; i++) {
                int tile = index * characters.length() + i;
                tiles[i] = new TextureRegion(font, tile % columns * tileSize, tile / columns * tileSize,
                        tileSize, tileSize);
            }
        }
    }
}
