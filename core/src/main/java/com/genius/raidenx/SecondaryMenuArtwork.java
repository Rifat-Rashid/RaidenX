package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

final class SecondaryMenuArtwork implements Disposable {
    final Panel pause;
    final Panel save;
    final MenuArtwork.OptionFrame pauseBackdrop;
    final MenuArtwork.OptionFrame pauseOpening;
    final MenuArtwork.OptionFrame initialsCursor;
    final float pauseBackdropX;
    final float pauseBackdropY;
    final float[] pauseOpeningGlint;
    final float[][] initialsOrigins;

    SecondaryMenuArtwork() {
        JsonValue data = new JsonReader().parse(Gdx.files.internal("secondary-menu-manifest.json"));
        JsonValue pauseData = data.require("pause");
        JsonValue saveData = data.require("result_save");
        pause = new Panel(pauseData);
        save = new Panel(saveData);
        pauseBackdrop = new MenuArtwork.OptionFrame(pauseData.require("backdrop"));
        pauseOpening = new MenuArtwork.OptionFrame(pauseData.require("opening"));
        pauseOpeningGlint = pauseData.require("opening_glint_origin").asFloatArray();
        initialsCursor = new MenuArtwork.OptionFrame(saveData.require("initials_cursor"));
        JsonValue origin = pauseData.require("backdrop_origin");
        pauseBackdropX = origin.getFloat(0);
        pauseBackdropY = origin.getFloat(1);
        initialsOrigins = positions(saveData.require("initials_origins"));
    }

    private static float[][] positions(JsonValue values) {
        float[][] result = new float[values.size][];
        int index = 0;
        for (JsonValue value : values) result[index++] = value.asFloatArray();
        return result;
    }

    @Override
    public void dispose() {
        pause.dispose();
        save.dispose();
        pauseBackdrop.texture.dispose();
        pauseOpening.texture.dispose();
        initialsCursor.texture.dispose();
    }

    static final class Panel implements Disposable {
        final MenuArtwork.OptionFrame[] frames;
        final float x;
        final float y;

        Panel(JsonValue data) {
            JsonValue origin = data.require("origin");
            x = origin.getFloat(0);
            y = origin.getFloat(1);
            JsonValue definitions = data.require("frames");
            frames = new MenuArtwork.OptionFrame[definitions.get(definitions.size - 1).getInt("source_frame") + 1];
            for (JsonValue definition : definitions) {
                frames[definition.getInt("source_frame")] = new MenuArtwork.OptionFrame(definition);
            }
        }

        @Override
        public void dispose() {
            for (MenuArtwork.OptionFrame frame : frames) {
                if (frame != null) frame.texture.dispose();
            }
        }
    }
}
