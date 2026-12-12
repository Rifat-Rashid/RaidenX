package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Sprite 1355. The small launch poses use nearest sampling, the four gradients use linear sampling. */
final class RedBombArtwork implements Disposable {
    private final int lastLaunch;
    private final float[][][] frames;
    private Texture launch;
    private Texture glows;

    RedBombArtwork() {
        this(new JsonReader().parse(Gdx.files.internal("red-bomb-layers.json")));
    }

    RedBombArtwork(JsonValue data) {
        lastLaunch = data.getInt("last_launch");
        JsonValue list = data.require("frames");
        frames = new float[list.size][][];
        int tick = 0;
        for (JsonValue frame : list) {
            float[][] layers = frames[tick++] = new float[frame.size][];
            int depth = 0;
            for (JsonValue layer : frame) layers[depth++] = layer.asFloatArray();
        }
    }

    float[][] frame(int tick) {
        return tick < 0 || tick >= frames.length ? frames[0] : frames[tick];
    }

    void draw(SpriteBatch batch, float x, float y, float scale, int tick) {
        float[][] layers = frame(tick);
        if (layers.length == 0) return;
        Texture page;
        if (tick <= lastLaunch) {
            if (launch == null) launch = new Texture(Gdx.files.internal("gfx/weapons/red-bomb-launch.png"));
            page = launch;
        } else {
            if (glows == null) {
                glows = new Texture(Gdx.files.internal("gfx/weapons/red-bomb-glows.png"));
                glows.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
            }
            page = glows;
        }
        float w = page.getWidth(), h = page.getHeight();
        for (float[] layer : layers) {
            // Flash x,y,width,height relative to the launch point, 8.8 alpha,
            // and clipped texture edges in pixels (left,top,right,bottom).
            // SpriteBatch's packed color has seven usable alpha bits.
            batch.setColor(1, 1, 1, Math.round(layer[4] * 127 / 256) * 2 / 255f);
            batch.draw(page, x + layer[0] * scale, y - (layer[1] + layer[3]) * scale,
                    layer[2] * scale, layer[3] * scale,
                    layer[5] / w, layer[8] / h, layer[7] / w, layer[6] / h);
        }
        batch.setColor(Color.WHITE);
    }

    @Override public void dispose() {
        if (launch != null) launch.dispose();
        if (glows != null) glows.dispose();
        launch = glows = null;
    }
}
