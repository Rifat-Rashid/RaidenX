package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.assets.AssetManager;
import com.badlogic.gdx.assets.loaders.TextureLoader;
import com.badlogic.gdx.audio.Music;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonValue;

/** An authored cinematic with one display page and optional lookahead. */
final class TimelineArtwork implements Disposable {
    private final int[] frames;
    private final String[] atlasPaths;
    private final int tileWidth;
    private final int tileHeight;
    private final int columns;
    private final int tilesPerPage;
    private final Music soundtrack;
    private final AssetManager pageLoader;
    private final TextureRegion region = new TextureRegion();
    private int currentPage = -1;
    private int queuedPage = -1;
    private int displayedFrame = -1;
    private Texture page;
    private final String layerFile;
    private CinematicLayers layers;

    TimelineArtwork(JsonValue definition) {
        this(definition, definition.getString("audio", null));
    }

    TimelineArtwork(JsonValue definition, String musicPath) {
        this(definition, musicPath, false);
    }

    TimelineArtwork(JsonValue definition, String musicPath, boolean prefetch) {
        frames = definition.require("tiles_by_source_frame").asIntArray();
        atlasPaths = definition.require("atlas_paths").asStringArray();
        tileWidth = definition.getInt("tile_width");
        tileHeight = definition.getInt("tile_height");
        columns = definition.getInt("columns");
        tilesPerPage = columns * definition.getInt("rows");
        int symbol = definition.getInt("source_sprite", 0);
        layerFile = symbol == 1188 ? "menu-motion.layers" : symbol == 1674 ? "factory-takeoff.layers"
                : symbol == 1819 ? "ending-scene.layers" : null;
        pageLoader = prefetch && layerFile == null ? new AssetManager() : null;
        soundtrack = musicPath == null ? null : Gdx.audio.newMusic(Gdx.files.internal(musicPath));
        if (soundtrack != null) {
            soundtrack.setLooping(false);
        }
    }

    Music soundtrack() {
        return soundtrack;
    }

    TextureRegion atFrame(int sourceFrame) {
        if (sourceFrame < 0 || sourceFrame >= frames.length || frames[sourceFrame] < 0) {
            return null;
        }
        if (layerFile != null) {
            if (layers == null) layers = new CinematicLayers(layerFile, tileHeight);
            displayedFrame = sourceFrame;
            return layers.atFrame(sourceFrame);
        }
        int tile = frames[sourceFrame];
        int wantedPage = tile / tilesPerPage;
        if (pageLoader != null) {
            pageLoader.update();
        }
        if (wantedPage != currentPage) {
            if (pageLoader == null) {
                releasePage();
                setPage(GameAssets.requireTexture(atlasPaths[wantedPage]), wantedPage);
            } else if (!loadPrefetchedPage(wantedPage)) {
                return region;
            }
        }
        int cell = tile % tilesPerPage;
        region.setRegion((cell % columns) * tileWidth, (cell / columns) * tileHeight, tileWidth, tileHeight);
        displayedFrame = sourceFrame;
        return region;
    }

    int displayedFrame() {
        return displayedFrame;
    }

    private boolean loadPrefetchedPage(int wantedPage) {
        if (queuedPage != wantedPage) {
            if (queuedPage >= 0) pageLoader.unload(atlasPaths[queuedPage]);
            queuePage(wantedPage);
        }
        String path = atlasPaths[wantedPage];
        if (page == null) {
            pageLoader.finishLoadingAsset(path);
        } else if (!pageLoader.isLoaded(path, Texture.class)) {
            return false;
        }
        int oldPage = currentPage;
        setPage(pageLoader.get(path, Texture.class), wantedPage);
        if (oldPage >= 0) pageLoader.unload(atlasPaths[oldPage]);
        queuedPage = -1;
        if (atlasPaths.length > 1) queuePage((wantedPage + 1) % atlasPaths.length);
        return true;
    }

    private void queuePage(int index) {
        queuedPage = index;
        String path = atlasPaths[index];
        TextureLoader.TextureParameter params = null;
        if (Gdx.app instanceof GameAssets.AndroidArtwork) {
            // Have libGDX prepare the next bomb page on its worker, just like a PNG.
            params = new TextureLoader.TextureParameter();
            params.textureData = ((GameAssets.AndroidArtwork) Gdx.app).vectorData(path);
        }
        pageLoader.load(path, Texture.class, params);
        pageLoader.update();
    }

    private void setPage(Texture texture, int index) {
        page = texture;
        page.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest);
        region.setTexture(page);
        currentPage = index;
    }

    void releasePage() {
        if (layers != null) {
            layers.dispose();
            layers = null;
        }
        if (pageLoader != null) {
            pageLoader.clear();
            queuedPage = -1;
        } else if (page != null) {
            page.dispose();
        }
        page = null;
        region.setTexture(null);
        currentPage = -1;
        displayedFrame = -1;
    }

    @Override
    public void dispose() {
        releasePage();
        if (pageLoader != null) pageLoader.dispose();
        if (soundtrack != null) {
            soundtrack.dispose();
        }
    }
}
