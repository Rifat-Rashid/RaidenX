package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Registered, color-transformed sprite 634 in Rocky Harbour. */
final class RockyFlyerArtwork implements Disposable {
    final float stageScaleY;
    final float hullX;
    final float hullY;

    private final RegisteredAtlas atlas;
    private final int firstDefeatFrame;

    RockyFlyerArtwork() {
        JsonValue data = new JsonReader().parse(Gdx.files.internal("stage3-flyer-manifest.json"));
        stageScaleY = data.getFloat("stage_scale_y");
        JsonValue origin = data.require("hull_origin");
        hullX = origin.getFloat(0);
        hullY = origin.getFloat(1);
        firstDefeatFrame = data.getInt("defeat_first_frame");
        atlas = new RegisteredAtlas(data.require("atlas"), data.getFloat("pixels_per_unit"));
    }

    RegisteredAtlasFrame live() { return atlas.frame("live", 0); }
    RegisteredAtlasFrame hull(int frame) { return atlas.frame("hull", frame - firstDefeatFrame); }
    RegisteredAtlasFrame burst(int frame) { return atlas.frame("burst", frame - firstDefeatFrame); }

    @Override
    public void dispose() {
        atlas.dispose();
    }
}
