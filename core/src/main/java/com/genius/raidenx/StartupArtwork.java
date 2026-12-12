package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

final class StartupArtwork implements Disposable {
    private static final int TITLE_FADE_START = 6;
    private static final int TITLE_FADE_END = 35;

    private final int[] tiles;
    private final Layer[][] layersByTile;
    private final String atlasPath;
    private Texture atlas;
    final int firstFrame;
    final int lastFrame;
    final int musicFrame;
    final float secondsBeforeMusic;
    final float musicDuration;
    private final int starfieldFirstFrame;
    private final int starfieldLastFrame;

    StartupArtwork() {
        this(new JsonReader().parse(Gdx.files.internal("startup-intro-manifest.json")),
                new JsonReader().parse(Gdx.files.internal("startup-layers.json")));
    }

    StartupArtwork(JsonValue manifest, JsonValue artwork) {
        tiles = manifest.require("tiles_by_source_frame").asIntArray();
        atlasPath = artwork.getString("atlas");
        JsonValue regions = artwork.require("regions");
        Layer[] poses = new Layer[regions.size];
        int index = 0;
        for (JsonValue region : regions) poses[index++] = new Layer(region);
        JsonValue plan = artwork.require("layers_by_tile");
        layersByTile = new Layer[plan.size][];
        int tile = 0;
        for (JsonValue row : plan) {
            Layer[] layers = new Layer[row.size];
            index = 0;
            for (JsonValue id : row) layers[index++] = poses[id.asInt()];
            layersByTile[tile++] = layers;
        }
        firstFrame = manifest.getInt("first_frame");
        lastFrame = manifest.getInt("last_frame");
        musicFrame = manifest.getInt("audio_start_frame", 136);
        secondsBeforeMusic = (musicFrame - firstFrame) / 60f;
        musicDuration = manifest.getFloat("audio_duration_ms", 7183) / 1000f;
        starfieldFirstFrame = manifest.getInt("starfield_first_frame");
        starfieldLastFrame = manifest.getInt("starfield_last_frame");
    }

    static final class Layer {
        final int x, y, width, height, left, top;
        final boolean backdrop;

        Layer(JsonValue region) {
            x = region.getInt(0);
            y = region.getInt(1);
            width = region.getInt(2);
            height = region.getInt(3);
            // Only single-pixel background swatches omit stage coordinates.
            backdrop = region.size == 4;
            left = backdrop ? 0 : region.getInt(4);
            top = backdrop ? 0 : region.getInt(5);
        }
    }

    Layer[] layersAt(int frame) {
        return layersByTile[tiles[frame]];
    }

    void draw(SpriteBatch batch, int frame, Rectangle area, float width, float height, boolean touch) {
        batch.setColor(Color.WHITE);
        if (frame < firstFrame || frame > lastFrame) return;
        Layer[] layers = layersAt(frame);
        if (layers.length == 0) return;
        if (atlas == null) {
            atlas = new Texture(Gdx.files.internal(atlasPath));
            atlas.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest);
        }
        float scale = area.width / ViewportLayout.WORLD_WIDTH;
        for (Layer layer : layers) {
            if (layer.backdrop) {
                // Flat flashes extend under phone insets. Desktop keeps the original stage bounds.
                batch.draw(atlas, touch ? 0 : area.x, touch ? 0 : height - area.y - area.height,
                        touch ? width : area.width, touch ? height : area.height,
                        layer.x, layer.y, 1, 1, false, false);
            } else {
                batch.draw(atlas, area.x + layer.left * scale, height - area.y - (layer.top + layer.height) * scale,
                        layer.width * scale, layer.height * scale,
                        layer.x, layer.y, layer.width, layer.height, false, false);
            }
        }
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
        if (atlas != null) {
            atlas.dispose();
            atlas = null;
        }
    }
}
