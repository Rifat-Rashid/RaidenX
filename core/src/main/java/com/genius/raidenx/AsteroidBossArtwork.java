package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** The Stage 6 boss display list, separated at the two authored turret pivots. */
final class AsteroidBossArtwork implements Disposable {
    final float stageScaleY;
    final int retainedBodyTicks;
    final Turret[] turrets;
    final SatelliteArtwork.Emitter[] smoke;
    final Sound engageCue;
    final Sound blastCue;
    final Sound shotCue;
    final RegisteredAtlas.FlashTrack fadeFlash;
    final RegisteredAtlas.FlashTrack coreFlash;
    private final RegisteredAtlas atlas;
    private final int darkTicks;
    private final int blinkTicks;

    AsteroidBossArtwork() {
        JsonValue manifest = new JsonReader().parse(Gdx.files.internal("stage6-boss-manifest.json"));
        stageScaleY = manifest.getFloat("stage_scale_y");
        retainedBodyTicks = manifest.getInt("retained_body_ticks");
        int[] light = manifest.require("light_frames").asIntArray();
        darkTicks = light[0];
        blinkTicks = darkTicks + light[1];
        atlas = new RegisteredAtlas(manifest.require("atlas"), manifest.getFloat("pixels_per_unit"));
        JsonValue definitions = manifest.require("turrets");
        turrets = new Turret[definitions.size];
        for (int i = 0; i < turrets.length; i++) turrets[i] = new Turret(definitions.get(i));
        smoke = SatelliteArtwork.readEmitters(manifest.require("smoke_emitters"));
        JsonValue tracks = manifest.require("flash_tracks");
        fadeFlash = new RegisteredAtlas.FlashTrack("fade_flash", tracks.require("fade_flash"));
        coreFlash = new RegisteredAtlas.FlashTrack("core_flash", tracks.require("core_flash"));
        JsonValue sounds = manifest.require("sounds");
        engageCue = sound(sounds, "engage");
        blastCue = sound(sounds, "blast");
        shotCue = sound(sounds, "enemy_shot");
    }

    RegisteredAtlasFrame body(boolean hit) { return frame("body", hit, 0); }
    RegisteredAtlasFrame turret(Turret turret, boolean hit) { return frame(turret.key, hit, 0); }
    RegisteredAtlasFrame foreground(boolean damaged, boolean hit, int age) {
        return frame(damaged ? "damaged" : "intact", hit, age % blinkTicks < darkTicks ? 0 : 1);
    }
    RegisteredAtlasFrame wreck() { return atlas.frame("wreck", 0); }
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

    static final class Turret {
        final String key;
        final float x;
        final float y;
        final float rotationOffset;

        Turret(JsonValue data) {
            key = data.getString("key");
            x = data.getFloat("x");
            y = data.getFloat("y");
            rotationOffset = data.getFloat("rotation_offset");
        }
    }
}
