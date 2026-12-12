package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonValue;
import java.util.HashMap;
import java.util.Map;

/** A lazily loaded atlas containing named registered pose sequences. */
final class RegisteredAtlas implements Disposable {
    private final JsonValue definition;
    private final float density;
    private final Map<String, RegisteredAtlasFrame[]> sequences = new HashMap<>();
    private Texture texture;

    RegisteredAtlas(JsonValue definition, float density) {
        this.definition = definition;
        this.density = density;
    }

    int length(String group) { return definition.require("frames").require(group).size; }

    RegisteredAtlasFrame frame(String group, int index) { return frames(group)[index]; }

    RegisteredAtlasFrame[] frames(String group) {
        return sequences.computeIfAbsent(group, this::loadFrames);
    }

    private RegisteredAtlasFrame[] loadFrames(String group) {
        if (texture == null) {
            texture = new Texture(Gdx.files.internal(definition.getString("path")));
            texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
        }
        JsonValue placements = definition.require("frames").require(group);
        RegisteredAtlasFrame[] frames = new RegisteredAtlasFrame[placements.size];
        for (int i = 0; i < frames.length; i++) {
            JsonValue row = placements.get(i);
            if (!row.isNull()) frames[i] = new RegisteredAtlasFrame(texture, row, density);
        }
        return frames;
    }

    @Override
    public void dispose() {
        if (texture != null) texture.dispose();
    }

    static final class FlashTrack {
        final String group;
        private final int firstAge;
        private final float[][] poses;

        FlashTrack(String group, JsonValue track) {
            this.group = group;
            firstAge = track.getInt("first_age");
            JsonValue rows = track.require("rows");
            poses = new float[rows.size][];
            for (int i = 0; i < poses.length; i++) poses[i] = rows.get(i).asFloatArray();
        }

        float[] pose(int age) {
            int index = age - firstAge;
            return index >= 0 && index < poses.length ? poses[index] : null;
        }
    }
}
