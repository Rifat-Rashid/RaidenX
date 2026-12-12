package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Authored layers and sound cues from the Stage Clear sprite. */
final class StageClearArtwork implements Disposable {
    final Layer plate;
    final Layer medals;
    final Sound reveal;
    final Sound row;
    final Sound count;
    final Sound saveComplete;
    private final Sound transfer;
    private long transferId = -1;

    StageClearArtwork() {
        JsonValue manifest = new JsonReader().parse(Gdx.files.internal("stage-clear-manifest.json"));
        plate = new Layer(manifest.require("plate"));
        medals = new Layer(manifest.require("medals"));
        JsonValue audio = manifest.require("audio");
        reveal = cue(audio.require("reveal"));
        row = cue(audio.require("row"));
        count = cue(audio.require("count"));
        saveComplete = cue(audio.require("save_complete"));
        transfer = cue(audio.require("transfer"));
    }

    void beginTransfer(float volume) {
        stopTransfer();
        if (volume > 0) transferId = transfer.loop(volume);
    }

    void stopTransfer() {
        if (transferId == -1) return;
        transfer.stop(transferId);
        transferId = -1;
    }

    private static Sound cue(JsonValue definition) {
        return Gdx.audio.newSound(Gdx.files.internal(definition.getString("path")));
    }

    @Override
    public void dispose() {
        stopTransfer();
        plate.texture.dispose();
        medals.texture.dispose();
        reveal.dispose();
        row.dispose();
        count.dispose();
        saveComplete.dispose();
        transfer.dispose();
    }

    static final class Layer {
        private final Texture texture;
        private final TextureRegion tile;
        private final float[] rect;
        private final int[] frames;
        private final int tileWidth;
        private final int tileHeight;
        private final int columns;

        Layer(JsonValue definition) {
            texture = new Texture(Gdx.files.internal(definition.getString("path")));
            texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
            tile = new TextureRegion(texture);
            rect = definition.require("rect").asFloatArray();
            frames = definition.require("frames").asIntArray();
            JsonValue size = definition.require("tile");
            tileWidth = size.getInt(0);
            tileHeight = size.getInt(1);
            columns = definition.getInt("columns");
        }

        void draw(SpriteBatch batch, Rectangle area, float scale, float height, int frame, int variant) {
            int index = frames[frame];
            if (index < 0) return;
            index += variant;
            tile.setRegion(index % columns * tileWidth, index / columns * tileHeight, tileWidth, tileHeight);
            batch.draw(tile, area.x + rect[0] * scale, height - area.y - (rect[1] + rect[3]) * scale,
                    rect[2] * scale, rect[3] * scale);
        }
    }
}
