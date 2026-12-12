package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Registered sprite 189 destruction and its three sprite 19 smoke emitters. */
final class SatelliteArtwork implements Disposable {
    final FairyArtwork.Clip smoke;
    final int smokeFirstFrame;
    final int smokeFrameCount;
    final Emitter[] emitters;
    final RegisteredAtlasFrame[] destruction;
    private final Texture destructionPage;
    private final Cue[] cues;

    SatelliteArtwork() {
        JsonValue manifest = new JsonReader().parse(Gdx.files.internal("satellite-art-manifest.json"));
        JsonValue smokeDefinition = manifest.require("smoke");
        smoke = new FairyArtwork.Clip(smokeDefinition);
        smokeFirstFrame = smokeDefinition.getInt("first_frame");
        smokeFrameCount = smokeDefinition.getInt("last_frame") - smokeFirstFrame + 1;
        emitters = readEmitters(manifest.require("damage_emitters"));

        JsonValue sequence = manifest.require("destruction");
        destructionPage = new Texture(Gdx.files.internal(sequence.getString("path")));
        float density = sequence.getFloat("pixels_per_unit");
        JsonValue frames = sequence.require("frames");
        destruction = new RegisteredAtlasFrame[frames.size];
        for (int index = 0; index < destruction.length; index++) {
            destruction[index] = new RegisteredAtlasFrame(destructionPage, frames.get(index), density);
        }
        JsonValue sounds = sequence.require("sounds");
        cues = new Cue[sounds.size];
        for (int index = 0; index < cues.length; index++) cues[index] = new Cue(sounds.get(index));
    }

    static Emitter[] readEmitters(JsonValue definitions) {
        Emitter[] result = new Emitter[definitions.size];
        for (int index = 0; index < result.length; index++) result[index] = new Emitter(definitions.get(index));
        return result;
    }

    void playDestructionCues(int age, float volume) {
        if (volume <= 0) return;
        for (Cue cue : cues) {
            if (cue.tick == age) cue.sound.play(volume * cue.gain);
        }
    }

    @Override
    public void dispose() {
        smoke.timeline.dispose();
        destructionPage.dispose();
        for (Cue cue : cues) cue.sound.dispose();
    }

    static final class Emitter {
        final float x;
        final float y;
        final float scale;

        Emitter(JsonValue source) {
            x = source.getFloat("x");
            y = source.getFloat("y");
            scale = source.getFloat("scale");
        }
    }

    private static final class Cue {
        final int tick;
        final float gain;
        final Sound sound;

        Cue(JsonValue source) {
            tick = source.getInt("tick");
            gain = source.getFloat("gain");
            sound = Gdx.audio.newSound(Gdx.files.internal(source.getString("path")));
        }
    }
}
