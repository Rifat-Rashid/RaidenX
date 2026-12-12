package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Registered hull, exhaust, flashes, and cues for Dread Battleship. */
final class BattleshipBossArtwork implements Disposable {
    final float stageScaleY;
    final int retainedBodyTicks;
    final SatelliteArtwork.Emitter[] smoke;
    final RegisteredAtlas.FlashTrack coreFlash;
    final RegisteredAtlas.FlashTrack fadeFlash;
    final Sound engageCue;
    final Sound blastCue;
    final Sound shotCue;
    private final RegisteredAtlas atlas;
    private final int lightDarkTicks;
    private final int lightCycle;
    private final int exhaustFirstTicks;
    private final int exhaustCycle;

    BattleshipBossArtwork() {
        JsonValue data = new JsonReader().parse(Gdx.files.internal("stage7-boss-manifest.json"));
        stageScaleY = data.getFloat("stage_scale_y");
        retainedBodyTicks = data.getInt("retained_body_ticks");
        atlas = new RegisteredAtlas(data.require("atlas"), data.getFloat("pixels_per_unit"));
        int[] light = data.require("light_frames").asIntArray();
        lightDarkTicks = light[0];
        lightCycle = lightDarkTicks + light[1];
        int[] exhaust = data.require("exhaust_frames").asIntArray();
        exhaustFirstTicks = exhaust[0];
        exhaustCycle = exhaustFirstTicks + exhaust[1];
        smoke = SatelliteArtwork.readEmitters(data.require("smoke_emitters"));
        JsonValue flashes = data.require("flash_tracks");
        coreFlash = new RegisteredAtlas.FlashTrack("core_flash", flashes.require("core_flash"));
        fadeFlash = new RegisteredAtlas.FlashTrack("fade_flash", flashes.require("fade_flash"));
        JsonValue sounds = data.require("sounds");
        engageCue = sound(sounds, "engage");
        blastCue = sound(sounds, "blast");
        shotCue = sound(sounds, "enemy_shot");
    }

    RegisteredAtlasFrame hull(boolean hit) { return frame("hull", hit, 0); }
    RegisteredAtlasFrame light(boolean hit, int age) {
        return frame("light", hit, age % lightCycle < lightDarkTicks ? 0 : 1);
    }
    RegisteredAtlasFrame exhaust(String key, boolean hit, int age) {
        return frame(key, hit, age % exhaustCycle < exhaustFirstTicks ? 0 : 1);
    }
    RegisteredAtlasFrame debris() { return atlas.frame("debris", 0); }
    RegisteredAtlasFrame flash(RegisteredAtlas.FlashTrack flash) { return atlas.frame(flash.group, 0); }

    private RegisteredAtlasFrame frame(String key, boolean hit, int index) {
        return atlas.frame(hit ? key + "_hit" : key, index);
    }

    private static Sound sound(JsonValue sounds, String key) {
        return Gdx.audio.newSound(Gdx.files.internal(sounds.require(key).getString("path")));
    }

    @Override
    public void dispose() {
        atlas.dispose();
        engageCue.dispose();
        blastCue.dispose();
        shotCue.dispose();
    }
}
