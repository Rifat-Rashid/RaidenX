package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Original menu display list translated to registered textures. */
final class MenuArtwork implements Disposable {
    private static final float TWIPS_PER_PIXEL = 20f;
    // Sprite 1188's depth-340 clip sets bn at the first frame and clears it at the second.
    private static final int[][] BOMB_BONUS_WINDOWS = {
            {50, 61}, {105, 116}, {198, 209}, {214, 221}, {374, 385}, {482, 493}, {643, 654},
            {698, 709}, {794, 801}, {861, 872}, {1074, 1085}, {1223, 1234}, {1290, 1301},
            {1507, 1518}, {1689, 1726}, {1916, 1927}, {1965, 1976}, {2013, 2024},
            {2062, 2073}, {2107, 2113}
    };

    final TimelineArtwork scenery;
    private final Texture foreground;
    final TextureRegion logo;
    final TextureRegion credit;
    final OptionFrame[] options;
    final OptionFrame volumeThumb;
    final float optionsX;
    final float optionsY;
    private final AudioRange main;
    private final AudioRange reprise;

    MenuArtwork() {
        JsonValue manifest = new JsonReader().parse(Gdx.files.internal("menu-animation-manifest.json"));
        scenery = new TimelineArtwork(manifest, null, true);
        foreground = texture(manifest.getString("foreground_path"));
        // The original foreground combines the logo and credit at twice the stage resolution.
        Rectangle strip = MenuButtonArtwork.CREDIT_HIT;
        logo = new TextureRegion(foreground, 0, 0, foreground.getWidth(), (int) strip.y * 2);
        credit = new TextureRegion(foreground, 0, (int) strip.y * 2, (int) strip.width * 2, (int) strip.height * 2);
        JsonValue origin = manifest.require("options_origin_twips");
        optionsX = origin.getFloat(0) / TWIPS_PER_PIXEL;
        optionsY = origin.getFloat(1) / TWIPS_PER_PIXEL;
        JsonValue definitions = manifest.require("options");
        options = new OptionFrame[definitions.get(definitions.size - 1).getInt("source_frame") + 1];
        for (JsonValue definition : definitions) {
            options[definition.getInt("source_frame")] = new OptionFrame(definition);
        }
        volumeThumb = new OptionFrame(manifest.require("volume_thumb"));
        main = new AudioRange(manifest.require("main_audio"));
        reprise = new AudioRange(manifest.require("return_audio"));
    }

    float mainStartSeconds() {
        return reprise.duration;
    }

    int cycleFrameAt(float seconds) {
        return seconds < reprise.duration ? frameAt(seconds, true) : frameAt(seconds - reprise.duration, false);
    }

    int frameAt(float seconds, boolean isReprise) {
        AudioRange range = isReprise ? reprise : main;
        int offset = (int) (seconds / range.duration * range.frameCount);
        return range.firstFrame + Math.max(0, Math.min(range.frameCount - 1, offset));
    }

    static boolean grantsBombBonus(int frame) {
        for (int[] window : BOMB_BONUS_WINDOWS) {
            if (frame < window[0]) return false;
            if (frame < window[1]) return true;
        }
        return false;
    }

    private static Texture texture(String path) {
        Texture texture = new Texture(Gdx.files.internal(path));
        texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
        return texture;
    }

    @Override
    public void dispose() {
        scenery.dispose();
        foreground.dispose();
        volumeThumb.texture.dispose();
        for (OptionFrame option : options) {
            if (option != null) {
                option.texture.dispose();
            }
        }
    }

    static final class OptionFrame {
        final Texture texture;
        final float width;
        final float height;
        final float pivotX;
        final float pivotY;

        OptionFrame(JsonValue definition) {
            texture = texture(definition.getString("path"));
            float density = definition.getFloat("pixels_per_unit");
            width = texture.getWidth() / density;
            height = texture.getHeight() / density;
            JsonValue pivot = definition.require("pivot");
            pivotX = pivot.getFloat(0) / density;
            pivotY = pivot.getFloat(1) / density;
        }
    }

    private static final class AudioRange {
        final float duration;
        final int firstFrame;
        final int frameCount;

        AudioRange(JsonValue definition) {
            duration = definition.getFloat("samples") / definition.getFloat("sample_rate");
            firstFrame = definition.getInt("frame_base");
            frameCount = definition.getInt("frame_scale");
        }
    }
}
