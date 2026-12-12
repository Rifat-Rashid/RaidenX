package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Registered art for the original ending timeline and the ending menu. */
final class CampaignEndingArtwork implements Disposable {
    private static final float TWIPS_PER_PIXEL = 20f;
    private static final float[] MENU_EDGES = {100, 143, 180, 217.5f, 254, 292};

    final TimelineArtwork cinematic;
    final TimelineArtwork bonusOverlay;
    final Texture galaxy;
    final Texture ground;
    final Texture postlude;
    final TextureRegion postludeStage;
    final MenuFrame[] options;
    final int menuFrame;
    final int portraitFirstFrame;
    final int groundFirstFrame;
    final int groundLastFrame;
    final int groundTileHeight;
    final int groundInitialY;
    final int groundStep;
    final float menuX;
    final float menuY;
    final float[][] glintOrigins;
    final int bonusNumberFirst;
    final int bonusNumberLast;

    CampaignEndingArtwork() {
        JsonValue data = new JsonReader().parse(Gdx.files.internal("ending-manifest.json"));
        cinematic = new TimelineArtwork(data.require("timeline"), data.require("sound").getString("path"));
        JsonValue bonusInfo = data.require("bonus_overlay");
        bonusOverlay = new TimelineArtwork(bonusInfo.require("timeline"));
        bonusNumberFirst = bonusInfo.getInt("number_first_frame");
        bonusNumberLast = bonusInfo.getInt("number_last_frame");
        galaxy = load("gfx/galaxy.png");

        JsonValue groundInfo = data.require("ground");
        ground = load(groundInfo.getString("path"));
        groundFirstFrame = groundInfo.getInt("first_source_frame");
        groundLastFrame = groundInfo.getInt("last_source_frame");
        groundTileHeight = groundInfo.getInt("tile_height");
        groundInitialY = groundInfo.getInt("initial_y");
        groundStep = groundInfo.getInt("step_per_tick");

        JsonValue menu = data.require("postlude");
        postlude = load(menu.getString("background"));
        postlude.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
        int stageHeight = postlude.getWidth() * (int) ViewportLayout.WORLD_HEIGHT / (int) ViewportLayout.WORLD_WIDTH;
        postludeStage = new TextureRegion(postlude, 0, menu.getInt("stage_top"), postlude.getWidth(), stageHeight);
        menuFrame = menu.getInt("frame");
        portraitFirstFrame = menu.getInt("portrait_first_frame");
        JsonValue origin = menu.require("options_origin_twips");
        menuX = origin.getFloat(0) / TWIPS_PER_PIXEL;
        menuY = origin.getFloat(1) / TWIPS_PER_PIXEL;
        JsonValue glints = menu.require("option_glint_twips");
        glintOrigins = new float[glints.size][2];
        for (int i = 0; i < glints.size; i++) {
            glintOrigins[i][0] = menuX + glints.get(i).getFloat(0) / TWIPS_PER_PIXEL;
            glintOrigins[i][1] = menuY + glints.get(i).getFloat(1) / TWIPS_PER_PIXEL;
        }
        JsonValue frames = menu.require("options");
        options = new MenuFrame[frames.size];
        int index = 0;
        for (JsonValue frame : frames) {
            options[index++] = new MenuFrame(frame);
        }
    }

    int groundY(int tick) {
        return Math.floorMod(groundInitialY + groundStep * tick, groundTileHeight) - groundTileHeight;
    }

    static int optionAt(float x, float y) {
        if (x < 12 || x > 297) {
            return -1;
        }
        for (int i = 0; i < MENU_EDGES.length - 1; i++) {
            if (y >= MENU_EDGES[i] && y < MENU_EDGES[i + 1]) {
                return i;
            }
        }
        return -1;
    }

    private static Texture load(String path) {
        Texture texture = new Texture(Gdx.files.internal(path));
        texture.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest);
        return texture;
    }

    @Override
    public void dispose() {
        cinematic.dispose();
        bonusOverlay.dispose();
        galaxy.dispose();
        ground.dispose();
        postlude.dispose();
        for (MenuFrame option : options) {
            option.texture.dispose();
        }
    }

    static final class MenuFrame {
        final Texture texture;
        final float width;
        final float height;
        final float pivotX;
        final float pivotY;

        MenuFrame(JsonValue data) {
            texture = load(data.getString("path"));
            float density = data.getFloat("pixels_per_unit");
            width = texture.getWidth() / density;
            height = texture.getHeight() / density;
            JsonValue pivot = data.require("pivot");
            pivotX = pivot.getFloat(0) / density;
            pivotY = pivot.getFloat(1) / density;
        }
    }
}
