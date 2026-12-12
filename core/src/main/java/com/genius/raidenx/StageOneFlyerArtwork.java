package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Registered residual hull and centered burst from the standard Stage 1 flyer. */
final class StageOneFlyerArtwork implements Disposable {
    final float stageScaleY;
    final float hullX;
    final float hullY;
    final Sound defeatCue;

    private final RegisteredAtlas atlas;
    private final int firstFrame;

    StageOneFlyerArtwork() {
        JsonValue data = new JsonReader().parse(Gdx.files.internal("stage1-flyer-manifest.json"));
        stageScaleY = data.getFloat("stage_scale_y");
        JsonValue hullOrigin = data.require("hull_origin");
        hullX = hullOrigin.getFloat(0);
        hullY = hullOrigin.getFloat(1);
        firstFrame = data.getInt("defeat_first_frame");
        atlas = new RegisteredAtlas(data.require("atlas"), data.getFloat("pixels_per_unit"));
        defeatCue = Gdx.audio.newSound(Gdx.files.internal(data.getString("defeat_audio")));
    }

    static boolean matches(int symbol) { return symbol == 169 || symbol == 170; }
    RegisteredAtlasFrame hull(int sourceFrame) { return atlas.frame("hull", sourceFrame - firstFrame); }
    RegisteredAtlasFrame burst(int sourceFrame) { return atlas.frame("burst", sourceFrame - firstFrame); }

    @Override
    public void dispose() {
        atlas.dispose();
        defeatCue.dispose();
    }
}
