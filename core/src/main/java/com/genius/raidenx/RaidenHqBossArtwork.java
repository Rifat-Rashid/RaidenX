package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Authored display lists and cues for the three Raiden HQ boss forms. */
final class RaidenHqBossArtwork implements Disposable {
    static final int OUTER = 986;
    static final int MIDDLE = 991;
    static final int CORE = 994;
    static final int[] DRAW_ORDER = {CORE, MIDDLE, OUTER};

    final float stageScaleY;
    final RegisteredAtlas.FlashTrack outerFade;
    final RegisteredAtlas.FlashTrack outerCore;
    final Sound blastCue;
    final Sound transitionCue;
    final Sound largeBlastCue;
    final Sound shotCue;

    private final RegisteredAtlas live;
    private final RegisteredAtlas effects;
    private final Form outer;
    private final Form middle;
    private final Form core;
    private final int pulseFrames;

    RaidenHqBossArtwork() {
        JsonValue manifest = new JsonReader().parse(Gdx.files.internal("stage8-boss-manifest.json"));
        float density = manifest.getFloat("pixels_per_unit");
        stageScaleY = manifest.getFloat("stage_scale_y");
        pulseFrames = manifest.getInt("pulse_frames");
        live = new RegisteredAtlas(manifest.require("live"), density);
        effects = new RegisteredAtlas(manifest.require("effects"), density);
        outer = new Form(manifest, OUTER);
        middle = new Form(manifest, MIDDLE);
        core = new Form(manifest, CORE);
        JsonValue flashes = manifest.require("flash_tracks");
        outerFade = new RegisteredAtlas.FlashTrack("986_fade_flash", flashes.require("986_fade_flash"));
        outerCore = new RegisteredAtlas.FlashTrack("986_core_flash", flashes.require("986_core_flash"));
        JsonValue sounds = manifest.require("sounds");
        blastCue = sound(sounds, "blast");
        transitionCue = sound(sounds, "transition");
        largeBlastCue = sound(sounds, "large_blast");
        shotCue = sound(sounds, "enemy_shot");
    }

    static boolean matches(int symbol) {
        return symbol == OUTER || symbol == MIDDLE || symbol == CORE;
    }

    Form form(int symbol) {
        if (symbol == OUTER) return outer;
        if (symbol == MIDDLE) return middle;
        if (symbol == CORE) return core;
        throw new IllegalArgumentException("Unknown Raiden HQ boss symbol " + symbol);
    }

    RegisteredAtlasFrame hull(Form form, int age, boolean hit) {
        int frame = form.symbol == OUTER ? 0 : age % pulseFrames;
        return live.frame(hit ? form.hitGroup : form.intactGroup, frame);
    }

    RegisteredAtlasFrame defeat(Form form, int age) {
        return age < form.effectFrames ? effects.frame(form.defeatGroup, age) : null;
    }

    RegisteredAtlasFrame flash(RegisteredAtlas.FlashTrack track) {
        return effects.frame(track.group, 0);
    }

    RegisteredAtlasFrame middleWreck() { return live.frame("991_wreck", 0); }
    RegisteredAtlasFrame coreWreck() { return live.frame("994_wreck", 0); }
    RegisteredAtlasFrame debris(Form form) { return live.frame(form.debrisGroup, 0); }

    private static Sound sound(JsonValue sounds, String key) {
        return Gdx.audio.newSound(Gdx.files.internal(sounds.require(key).getString("path")));
    }

    @Override
    public void dispose() {
        live.dispose();
        effects.dispose();
        blastCue.dispose();
        transitionCue.dispose();
        largeBlastCue.dispose();
        shotCue.dispose();
    }

    static final class Form {
        final int symbol;
        final SatelliteArtwork.Emitter[] smoke;
        final int retainedSmokeTicks;
        final int debrisCount;
        private final String intactGroup;
        private final String hitGroup;
        private final String defeatGroup;
        private final String debrisGroup;
        private final int effectFrames;
        private final float[] bodyOpacity;

        Form(JsonValue manifest, int symbol) {
            this.symbol = symbol;
            String id = Integer.toString(symbol);
            intactGroup = id + "_intact";
            hitGroup = id + "_hit";
            defeatGroup = id + "_defeat";
            JsonValue data = manifest.require("defeat").require(id);
            bodyOpacity = data.require("body_opacity").asFloatArray();
            retainedSmokeTicks = data.getInt("retained_smoke_ticks");
            smoke = SatelliteArtwork.readEmitters(manifest.require("smoke_emitters").require(id));
            JsonValue debris = data.require("debris");
            debrisCount = debris.getInt("count");
            debrisGroup = "debris_" + debris.getInt("source_frame");
            JsonValue sequence = manifest.require("effects").require("frames").get(defeatGroup);
            effectFrames = sequence == null ? 0 : sequence.size;
        }

        float bodyOpacity(int age) {
            return age < bodyOpacity.length ? bodyOpacity[age] : 0;
        }
    }
}
