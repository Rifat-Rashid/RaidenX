package com.genius.raidenx;

import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.utils.JsonValue;

/** An atlas tile and its registration point in stage units. */
final class RegisteredAtlasFrame {
    final TextureRegion region;
    final float pivotX;
    final float pivotY;
    final float width;
    final float height;

    RegisteredAtlasFrame(Texture page, JsonValue source, float density) {
        region = new TextureRegion(page, source.getInt(0), source.getInt(1), source.getInt(2), source.getInt(3));
        pivotX = source.getFloat(4) / density;
        pivotY = source.getFloat(5) / density;
        width = region.getRegionWidth() / density;
        height = region.getRegionHeight() / density;
    }
}
