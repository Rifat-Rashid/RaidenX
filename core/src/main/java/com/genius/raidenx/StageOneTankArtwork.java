package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Registered hull and barrel poses from the Mildew Forest tank. */
final class StageOneTankArtwork implements Disposable {
    final float stageScaleY;
    final float turretX;
    final float turretY;
    final float turretRotationOffset;
    final Sound defeatCue;
    private final RegisteredAtlas atlas;
    private final int wreckLength;
    private final int wreckLoopStart;

    StageOneTankArtwork() {
        JsonValue data = new JsonReader().parse(Gdx.files.internal("stage1-tank-manifest.json"));
        stageScaleY = data.getFloat("stage_scale_y");
        JsonValue origin = data.require("turret_origin");
        turretX = origin.getFloat(0);
        turretY = origin.getFloat(1);
        turretRotationOffset = data.getFloat("turret_rotation_offset");
        atlas = new RegisteredAtlas(data.require("atlas"), data.getFloat("pixels_per_unit"));
        defeatCue = Gdx.audio.newSound(Gdx.files.internal(data.getString("defeat_audio")));
        wreckLength = atlas.length("wreck");
        wreckLoopStart = data.getInt("wreck_loop_start");
    }

    RegisteredAtlasFrame hull(boolean hit) { return atlas.frame(hit ? "hull_hit" : "hull", 0); }

    RegisteredAtlasFrame turret(boolean muzzleFlash, boolean hit) {
        return atlas.frame(hit ? "turret_hit" : "turret", muzzleFlash ? 1 : 0);
    }

    RegisteredAtlasFrame defeat(int age) { return atlas.frame("defeat", age); }

    RegisteredAtlasFrame defeatHull(int age) { return atlas.frame("defeat_hull", age); }

    RegisteredAtlasFrame defeatTurret(int age) { return atlas.frame("defeat_turret", age); }

    RegisteredAtlasFrame wreck(int age) {
        int frame = age < wreckLength ? age : wreckLoopStart + (age - wreckLoopStart) % (wreckLength - wreckLoopStart);
        return atlas.frame("wreck", frame);
    }

    @Override
    public void dispose() {
        atlas.dispose();
        defeatCue.dispose();
    }
}
