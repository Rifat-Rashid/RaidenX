package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** The shared sprite 135 loop, registered to its parent boss's local coordinates. */
final class BossDamageSmoke implements Disposable {
    private final RegisteredAtlas atlas;
    private final float[][] particles;
    private RegisteredAtlasFrame particle;

    BossDamageSmoke(int parent) {
        this(parent, new JsonReader().parse(Gdx.files.internal("boss-damage-smoke.json")));
    }

    BossDamageSmoke(int parent, JsonValue data) {
        atlas = new RegisteredAtlas(data.require("atlas"), data.getFloat("pixels_per_unit"));
        JsonValue placement = data.require("parents").require(Integer.toString(parent));
        float x = placement.getFloat(0), y = placement.getFloat(1), scale = placement.getFloat(2);
        JsonValue frames = data.require("particles");
        particles = new float[frames.size][];
        int index = 0;
        for (JsonValue frame : frames) {
            float[] row = frame.asFloatArray();
            // x, y, scale, opacity in SWF depth order. The renderer applies stage Y scaling once.
            for (int i = 0; i < row.length; i += 4) {
                row[i] = x + row[i] * scale;
                row[i + 1] = y + row[i + 1] * scale;
                row[i + 2] *= scale;
            }
            particles[index++] = row;
        }
    }

    RegisteredAtlasFrame frame() {
        if (particle == null) particle = atlas.frame("smoke", 0);
        return particle;
    }

    float[] particles(int age) {
        return particles[age % particles.length];
    }

    @Override public void dispose() {
        atlas.dispose();
    }
}
