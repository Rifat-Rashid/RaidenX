package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Sprite 907's rotating rock, contact tint, and registered defeat burst. */
final class BattleshipAsteroidArtwork implements Disposable {
    private final RegisteredAtlas atlas;
    private final RegisteredAtlas defeatAtlas;
    private final int defeatFirstFrame;
    private final float[] rockOpacity;

    BattleshipAsteroidArtwork() {
        JsonValue data = new JsonReader().parse(Gdx.files.internal("stage7-asteroid-manifest.json"));
        float density = data.getFloat("pixels_per_unit");
        atlas = new RegisteredAtlas(data.require("atlas"), density);
        JsonValue defeat = data.require("defeat");
        defeatAtlas = new RegisteredAtlas(defeat.require("atlas"), density);
        defeatFirstFrame = defeat.getInt("source_first_frame");
        rockOpacity = defeat.require("rock_alpha").asFloatArray();
    }

    RegisteredAtlasFrame rock(int pose, boolean hit) { return atlas.frame(hit ? "rock_hit" : "rock", pose); }
    RegisteredAtlasFrame burst(int sourceFrame) { return defeatAtlas.frame("burst", sourceFrame - defeatFirstFrame); }

    float rockOpacity(int sourceFrame) {
        int index = sourceFrame - defeatFirstFrame;
        return index >= rockOpacity.length ? 0 : rockOpacity[index];
    }

    @Override
    public void dispose() {
        atlas.dispose();
        defeatAtlas.dispose();
    }
}
