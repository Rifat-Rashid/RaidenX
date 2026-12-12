package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Authored fairy and prize clips registered to their stage origins. */
final class FairyArtwork implements Disposable {
    final Clip departure;
    final Clip returning;
    final Clip maxed;
    final Clip fullPower;
    final float returnX;
    final float returnY;

    FairyArtwork() {
        JsonValue manifest = new JsonReader().parse(Gdx.files.internal("fairy-rescue-manifest.json"));
        departure = new Clip(manifest.require("departure"));
        JsonValue returningArt = manifest.require("return");
        returning = new Clip(returningArt);
        JsonValue origin = returningArt.require("origin");
        returnX = origin.getFloat(0);
        returnY = origin.getFloat(1);
        JsonValue prizes = manifest.require("prizes");
        maxed = new Clip(prizes.require("maxed"));
        fullPower = new Clip(prizes.require("full_power"));
    }

    @Override
    public void dispose() {
        departure.timeline.dispose();
        returning.timeline.dispose();
        maxed.timeline.dispose();
        fullPower.timeline.dispose();
    }

    static final class Clip {
        final TimelineArtwork timeline;
        final float pivotX;
        final float pivotY;
        final float width;
        final float height;

        Clip(JsonValue definition) {
            JsonValue data = definition.require("timeline");
            timeline = new TimelineArtwork(data);
            float density = data.getFloat("pixels_per_unit");
            JsonValue pivot = data.require("pivot");
            pivotX = pivot.getFloat(0) / density;
            pivotY = pivot.getFloat(1) / density;
            width = data.getFloat("tile_width") / density;
            height = data.getFloat("tile_height") / density;
        }
    }
}
