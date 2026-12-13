package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

final class StartScreenArtwork implements Disposable {
    final Texture backdrop;
    final Texture foreground;
    final Rectangle startHit;
    final float planeX;
    final float planeY;
    // Sprite 59 places sprite 58 at (-1, 0) twips. Its two bitmap fills
    // share a 23-unit width and a pivot 14 units below the nose.
    static final float PLANE_WIDTH = 23 * 1.0019989f;
    static final float PLANE_PIVOT_X = PLANE_WIDTH / 2 + 0.05f;
    static final float PLANE_PIVOT_Y = 14;
    final Texture[] plane;
    final MenuArtwork.OptionFrame laser;
    final MenuArtwork.OptionFrame homing;
    final MenuArtwork.OptionFrame star;
    private final RegisteredAtlas effects;
    private final int asteroidFirstFrame;
    private final int asteroidInvisibleHullFrame;
    private final int[] asteroidFrameOffsets;

    StartScreenArtwork() {
        JsonValue data = new JsonReader().parse(Gdx.files.internal("start-screen-manifest.json"));
        backdrop = texture(data.getString("backdrop_path"));
        foreground = texture(data.getString("foreground_path"));
        JsonValue hit = data.require("start_hit_rect");
        startHit = new Rectangle(hit.getFloat(0), hit.getFloat(1), hit.getFloat(2), hit.getFloat(3));
        JsonValue origin = data.require("plane_origin");
        planeX = origin.getFloat(0);
        planeY = origin.getFloat(1);
        String[] bitmaps = data.require("plane_bitmaps").asStringArray();
        plane = new Texture[] {texture(bitmaps[0]), texture(bitmaps[1])};
        laser = new MenuArtwork.OptionFrame(data.require("laser"));
        homing = new MenuArtwork.OptionFrame(data.require("homing"));
        star = new MenuArtwork.OptionFrame(data.require("star"));
        JsonValue detail = new JsonReader().parse(Gdx.files.internal("start-screen-effects-manifest.json"));
        asteroidFirstFrame = detail.require("source_first_frames").getInt("asteroid");
        asteroidInvisibleHullFrame = detail.getInt("asteroid_invisible_hull_frame");
        asteroidFrameOffsets = detail.require("asteroid_frame_offsets").asIntArray();
        effects = new RegisteredAtlas(detail.require("atlas"), detail.getFloat("pixels_per_unit"));
    }

    RegisteredAtlasFrame asteroid(int frame, int hullFrame) {
        int offset = asteroidFrameOffsets[frame - asteroidFirstFrame];
        int hullPose = frame < asteroidInvisibleHullFrame ? (hullFrame - 1) / 2 : 0;
        return effects.frame("asteroid", offset + hullPose);
    }
    RegisteredAtlasFrame muzzle() { return effects.frame("muzzle", 0); }

    RegisteredAtlasFrame impact(TitleAnimation.Impact impact) {
        return effects.frame(impact.missile ? "missile_impact" : "laser_impact", impact.frame - 1);
    }

    private static Texture texture(String path) {
        return GameAssets.requireTexture(path);
    }

    @Override
    public void dispose() {
        backdrop.dispose();
        foreground.dispose();
        for (Texture frame : plane) frame.dispose();
        laser.texture.dispose();
        homing.texture.dispose();
        star.texture.dispose();
        effects.dispose();
    }
}
