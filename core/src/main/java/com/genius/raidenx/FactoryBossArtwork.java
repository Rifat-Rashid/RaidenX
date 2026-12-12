package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Authored animation layers for the Factory's three linked boss clips. */
final class FactoryBossArtwork implements Disposable {
    static final int GROUND = 790;
    static final int AIR = 797;
    static final int FINAL = 810;
    final float stageScaleY;
    final Sound warningCue;
    final Sound takeoffCue;
    final Sound airLaunchCue;
    final Sound transitionCue;
    final Sound defeatCue;
    final Sound largeDefeatCue;
    final Sound shotCue;
    final RegisteredAtlas.FlashTrack groundCore;
    final RegisteredAtlas.FlashTrack groundFade;
    final RegisteredAtlas.FlashTrack airCore;
    final RegisteredAtlas.FlashTrack finalCore;
    private final RegisteredAtlas live;
    private final RegisteredAtlas effects;
    private final SatelliteArtwork.Emitter[] groundSmoke;
    private final SatelliteArtwork.Emitter[] airSmoke;
    private final SatelliteArtwork.Emitter[] finalSmoke;

    FactoryBossArtwork() {
        JsonValue manifest = new JsonReader().parse(Gdx.files.internal("stage5-boss-manifest.json"));
        float density = manifest.getFloat("pixels_per_unit");
        stageScaleY = manifest.getFloat("stage_scale_y");
        live = new RegisteredAtlas(manifest.require("live"), density);
        effects = new RegisteredAtlas(manifest.require("effects"), density);
        JsonValue emitters = manifest.require("smoke_emitters");
        groundSmoke = SatelliteArtwork.readEmitters(emitters.require("790"));
        airSmoke = SatelliteArtwork.readEmitters(emitters.require("797"));
        finalSmoke = SatelliteArtwork.readEmitters(emitters.require("810"));
        JsonValue groundFlashes = manifest.require("ground_flash_tracks");
        groundCore = new RegisteredAtlas.FlashTrack("790_core_flash", groundFlashes.require("790_core_flash"));
        groundFade = new RegisteredAtlas.FlashTrack("790_fade_flash", groundFlashes.require("790_fade_flash"));
        JsonValue airFlashes = manifest.require("air_core_flash_tracks");
        airCore = new RegisteredAtlas.FlashTrack("790_core_flash", airFlashes.require("797_defeat"));
        finalCore = new RegisteredAtlas.FlashTrack("790_core_flash", airFlashes.require("810_defeat"));
        JsonValue sounds = manifest.require("sounds");
        warningCue = sound(sounds, "warning");
        takeoffCue = sound(sounds, "takeoff");
        airLaunchCue = sound(sounds, "air_launch");
        transitionCue = sound(sounds, "final_transition");
        defeatCue = sound(sounds, "defeat");
        largeDefeatCue = sound(sounds, "large_defeat");
        shotCue = sound(sounds, "enemy_shot");
    }

    static boolean matches(int symbol) { return symbol == GROUND || symbol == AIR || symbol == FINAL; }

    RegisteredAtlasFrame shell(int symbol, int age, boolean hit) {
        int jet = age / 2 % 2;
        int index = symbol == GROUND ? 0 : symbol == AIR ? jet : 2 * jet + (age % 21 >= 10 ? 1 : 0);
        return live.frame(symbol + (hit ? "_hit" : "_intact"), index);
    }

    RegisteredAtlasFrame hatch(int age) { return live.frame("790_hatch", 1 + age % 2); }
    RegisteredAtlasFrame fallingBody() { return live.frame("790_falling_body", 0); }
    RegisteredAtlasFrame wreck() { return live.frame("790_wreck", 0); }

    SatelliteArtwork.Emitter[] smoke(int symbol) {
        return symbol == GROUND ? groundSmoke : symbol == AIR ? airSmoke : finalSmoke;
    }

    RegisteredAtlasFrame transition(int symbol, int frame) {
        int age = frame - (symbol == AIR ? 31 : 423);
        return symbol != GROUND && age >= 0 && age < 16 ? effects.frame(symbol + "_transition", age) : null;
    }

    RegisteredAtlasFrame defeat(int symbol, int age) {
        String group = symbol + "_defeat";
        return age < effects.length(group) ? effects.frame(group, age) : null;
    }

    RegisteredAtlasFrame fuel(int age) { return effects.frame("fuel", age); }
    RegisteredAtlasFrame debris(int symbol) { return effects.frame(symbol == FINAL ? "debris_7" : "debris_8", 0); }
    RegisteredAtlasFrame flash(RegisteredAtlas.FlashTrack flash) { return effects.frame(flash.group, 0); }

    private static Sound sound(JsonValue sounds, String key) {
        return Gdx.audio.newSound(Gdx.files.internal(sounds.require(key).getString("path")));
    }

    @Override
    public void dispose() {
        live.dispose();
        effects.dispose();
        warningCue.dispose();
        takeoffCue.dispose();
        airLaunchCue.dispose();
        transitionCue.dispose();
        defeatCue.dispose();
        largeDefeatCue.dispose();
        shotCue.dispose();
    }
}
