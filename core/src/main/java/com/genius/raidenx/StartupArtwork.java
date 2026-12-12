package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

final class StartupArtwork implements Disposable {
    private static final int TITLE_FADE_START = 6;
    private static final int TITLE_FADE_END = 35;

    final TimelineArtwork timeline;
    final int firstFrame;
    final int lastFrame;
    final int musicFrame;
    final float secondsBeforeMusic;
    final float musicDuration;
    private final int starfieldFirstFrame;
    private final int starfieldLastFrame;

    StartupArtwork() {
        JsonValue manifest = new JsonReader().parse(Gdx.files.internal("startup-intro-manifest.json"));
        timeline = new TimelineArtwork(manifest);
        firstFrame = manifest.getInt("first_frame");
        lastFrame = manifest.getInt("last_frame");
        musicFrame = manifest.getInt("audio_start_frame", 136);
        secondsBeforeMusic = (musicFrame - firstFrame) / 60f;
        musicDuration = manifest.getFloat("audio_duration_ms", 7183) / 1000f;
        starfieldFirstFrame = manifest.getInt("starfield_first_frame");
        starfieldLastFrame = manifest.getInt("starfield_last_frame");
    }

    int frameBeforeMusic(float seconds) {
        return Math.min(musicFrame - 1, firstFrame + (int) (seconds * 60f));
    }

    int frameWithMusic(float seconds) {
        return musicFrame + Math.min(lastFrame - musicFrame,
                (int) (seconds / musicDuration * (lastFrame - musicFrame)));
    }

    boolean showsStarfield(int frame) { return frame >= starfieldFirstFrame && frame <= starfieldLastFrame; }

    int starfieldTick(float elapsed) {
        // Sprite 27 keeps its 60 Hz enter-frame callback after the root starts following the music.
        return Math.max(0, (int) (elapsed * 60f) - (starfieldFirstFrame - firstFrame));
    }

    static boolean isTitleFade(int frame) {
        return frame >= TITLE_FADE_START && frame < TITLE_FADE_END;
    }

    static float titleFadeOpacity(int frame) {
        // Root depth 992 fades shape 11 from alpha 0 to 255 in 29 frame intervals.
        return Math.round(255f * (frame - TITLE_FADE_START) / (TITLE_FADE_END - TITLE_FADE_START)) / 255f;
    }

    @Override
    public void dispose() {
        timeline.dispose();
    }
}
