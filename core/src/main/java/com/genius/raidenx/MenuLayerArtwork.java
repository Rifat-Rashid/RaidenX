package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.graphics.glutils.ShaderProgram;
import com.badlogic.gdx.math.Affine2;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Display lists for button 1085 and confirmation 1291. Labels keep their original 2x sampling. */
final class MenuLayerArtwork implements Disposable {
    private final String prefix;
    private final int[][] rectangles;
    private final int textCount;
    private final TextureRegion[] regions;
    private final float[][][] frames;
    private final int loopFrom;
    private final Affine2 transform = new Affine2();
    private Texture text;
    private Texture effects;
    private ShaderProgram shader;

    MenuLayerArtwork(String name) {
        this(name, new JsonReader().parse(Gdx.files.internal("menu-" + name + "-layers.json")));
    }

    MenuLayerArtwork(String name, JsonValue data) {
        prefix = "gfx/menu-" + name + "-layers-";
        JsonValue labels = data.require("text");
        JsonValue sprites = data.require("effects");
        textCount = labels.size;
        rectangles = new int[textCount + sprites.size][];
        regions = new TextureRegion[rectangles.length];
        int index = 0;
        for (JsonValue region : labels) rectangles[index++] = region.asIntArray();
        for (JsonValue region : sprites) rectangles[index++] = region.asIntArray();
        frames = new float[data.require("frames").size][][];
        loopFrom = data.getInt("loop_from", -1);
        int frame = 0;
        for (JsonValue layers : data.require("frames")) {
            float[][] row = frames[frame++] = new float[layers.size][];
            index = 0;
            for (JsonValue layer : layers) row[index++] = layer.asFloatArray();
        }
    }

    float[][] frame(int sourceFrame) {
        if (loopFrom >= 0 && sourceFrame >= frames.length) {
            sourceFrame = loopFrom + (sourceFrame - loopFrom) % (frames.length - loopFrom);
        }
        return frames[Math.min(sourceFrame, frames.length - 1)];
    }

    // Each row holds the region, a Flash unit-square matrix (a,b,c,d,tx,ty),
    // then the RGB multiplier, red/blue and green offsets, and alpha multiplier.
    static void place(Affine2 out, float[] layer, Rectangle area, float scale, float height) {
        // SpriteBatch starts at the lower left. Flash starts at the upper left.
        out.m00 = layer[1] * scale;
        out.m10 = -layer[2] * scale;
        out.m01 = -layer[3] * scale;
        out.m11 = layer[4] * scale;
        out.m02 = area.x + (layer[5] + layer[3]) * scale;
        out.m12 = height - area.y - (layer[6] + layer[4]) * scale;
    }

    void draw(SpriteBatch batch, Rectangle area, float scale, float screenHeight, int sourceFrame) {
        if (sourceFrame < 0) return;
        drawLayers(batch, area, scale, screenHeight, frame(sourceFrame), null);
    }

    void drawStart(SpriteBatch batch, Rectangle area, float scale, float screenHeight, int sourceFrame, boolean over) {
        // Only the label responds to hover/press. The sparks follow the title clock.
        drawLayers(batch, area, scale, screenHeight, frame(sourceFrame), over ? null : frames[0][0]);
    }

    private void drawLayers(SpriteBatch batch, Rectangle area, float scale, float screenHeight,
                            float[][] layers, float[] label) {
        if (layers.length == 0) return;
        if (text == null) text = load("text", 0, textCount, Texture.TextureFilter.Nearest);
        batch.setColor(Color.WHITE);
        ShaderProgram previous = null;
        for (int i = 0; i < layers.length; i++) {
            float[] layer = i == 0 && label != null ? label : layers[i];
            int index = (int) layer[0];
            // The display lists place all text below the tinted effect sprites.
            if (index >= textCount) {
                if (previous == null) {
                    if (effects == null) {
                        effects = load("fx", textCount, regions.length, Texture.TextureFilter.Linear);
                        shader = new ShaderProgram(Gdx.files.internal("gfx/menu-sparks.vert"),
                                Gdx.files.internal("gfx/menu-sparks.frag"));
                        if (!shader.isCompiled()) throw new IllegalStateException(shader.getLog());
                    }
                    previous = batch.getShader();
                    batch.setShader(shader);
                    // Clip to the authored stage even when the portrait backdrop extends beyond it.
                    shader.setUniformf("u_bounds", area.x, screenHeight - area.y, 1 / area.width, -1 / area.height);
                }
                batch.setColor(Math.min(255, layer[7]) / 255, layer[8] / 255, layer[9] / 255,
                        Math.round(layer[10] * 127 / 256) * 2 / 255f);
            }
            place(transform, layer, area, scale, screenHeight);
            batch.draw(regions[index], 1, 1, transform);
        }
        if (previous != null) {
            batch.setShader(previous);
            batch.setColor(Color.WHITE);
        }
    }

    private Texture load(String suffix, int first, int end, Texture.TextureFilter filter) {
        Texture page = GameAssets.requireTexture(prefix + suffix + ".png");
        page.setFilter(filter, filter);
        for (int i = first; i < end; i++) {
            int[] rect = rectangles[i];
            regions[i] = new TextureRegion(page, rect[0], rect[1], rect[2], rect[3]);
        }
        return page;
    }

    void release() {
        if (text != null) text.dispose();
        if (effects != null) effects.dispose();
        if (shader != null) shader.dispose();
        text = effects = null;
        shader = null;
        java.util.Arrays.fill(regions, null);
    }

    @Override public void dispose() {
        release();
    }
}
