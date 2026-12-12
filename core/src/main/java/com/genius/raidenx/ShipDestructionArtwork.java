package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** The ship's authored destruction layers and frame-four cue. */
final class ShipDestructionArtwork implements Disposable {
    final RegisteredAtlasFrame[] burst;
    final RegisteredAtlasFrame wash;
    final RegisteredAtlasFrame[] hull;
    final RegisteredAtlasFrame[] debris;
    final RegisteredAtlasFrame[] plasmaGlare;
    final Sound cue;
    private final Texture page;
    private final float density;

    ShipDestructionArtwork() {
        JsonValue manifest = new JsonReader().parse(Gdx.files.internal("ship-death-manifest.json"));
        page = new Texture(Gdx.files.internal(manifest.getString("path")));
        page.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
        density = manifest.getFloat("pixels_per_unit");
        burst = frames(manifest.require("burst"));
        wash = new RegisteredAtlasFrame(page, manifest.require("wash"), density);
        hull = frames(manifest.require("hull"));
        debris = frames(manifest.require("debris"));
        plasmaGlare = frames(manifest.require("plasma_glare"));
        cue = Gdx.audio.newSound(Gdx.files.internal(manifest.require("sound").getString("path")));
    }

    private RegisteredAtlasFrame[] frames(JsonValue source) {
        RegisteredAtlasFrame[] frames = new RegisteredAtlasFrame[source.size];
        for (int i = 0; i < frames.length; i++) frames[i] = new RegisteredAtlasFrame(page, source.get(i), density);
        return frames;
    }

    @Override
    public void dispose() {
        page.dispose();
        cue.dispose();
    }
}
