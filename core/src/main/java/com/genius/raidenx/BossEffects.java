package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.math.Affine2;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.util.HashMap;
import java.util.Map;

/** One page for the original burst gradients, shell parts and debris used by five stages. */
final class BossEffects implements Disposable {
    private final JsonValue data = new JsonReader().parse(Gdx.files.internal("boss-effects.json"));
    final RegisteredAtlas atlas = new RegisteredAtlas(data, 2);
    private final Map<String, Burst[]> sequences = new HashMap<>();

    Burst[] sequence(String name) {
        return sequences.computeIfAbsent(name, this::load);
    }

    private Burst[] load(String name) {
        JsonValue frames = data.require("bursts").require(name);
        Burst[] result = new Burst[frames.size];
        for (int i = 0; i < result.length; i++) {
            JsonValue row = frames.get(i);
            if (row.size > 0) result[i] = new Burst(atlas.frames("parts"), row.asFloatArray());
        }
        return result;
    }

    @Override public void dispose() {
        atlas.dispose();
    }

    static final class Burst {
        private final RegisteredAtlasFrame[] parts;
        private final float[] placements;

        Burst(RegisteredAtlasFrame[] parts, float[] placements) {
            this.parts = parts;
            this.placements = placements;
        }

        void draw(SpriteBatch batch, Affine2 parent, Affine2 local) {
            // Each placement retains Flash's depth order, including mirrored exhaust jets.
            for (int i = 0; i < placements.length; i += 6) {
                RegisteredAtlasFrame part = parts[(int) placements[i]];
                local.set(parent).translate(placements[i + 1], -placements[i + 2])
                        .scale(placements[i + 3], placements[i + 4])
                        .translate(-part.pivotX, part.pivotY - part.height);
                batch.setColor(1, 1, 1, placements[i + 5]);
                batch.draw(part.region, part.width, part.height, local);
            }
            batch.setColor(Color.WHITE);
        }
    }
}
