package com.genius.raidenx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;

/** Portrait-only scenery outside the original Stage 1 camera. */
final class PortraitLaunch {
    private PortraitLaunch() {}

    static float carrierY(int[] positions, int tick) {
        if (tick < positions.length) return positions[tick] / 20f;
        // Sprite 890 removes the carrier as its nose crosses y=350. Continue
        // its eased descent in the extra space below the original playfield.
        int end = positions.length - 1;
        int dt = tick - end;
        int speed = positions[end] - positions[end - 1];
        float acceleration = (speed - (positions[end - 8] - positions[end - 9])) / 8f;
        return (positions[end] + speed * dt + acceleration * dt * (dt + 1) / 2) / 20f;
    }

    // Both the closing mosaic and the opening doors have the same 240 x 320
    // metal panel within a 300 x 350 black matte. Keep the red emblem unique.
    static void doors(SpriteBatch batch, Texture atlas, int x, int y, float width, float height) {
        if (width <= 0 || height <= 0) return;
        float scale = width / 240f;
        float bottom = (height - 320 * scale) / 2;
        x += 30;
        y += 15;
        batch.setColor(Color.WHITE);
        batch.draw(atlas, 0, bottom, width, 320 * scale, x, y, 240, 320, false, false);
        float top = bottom + 320 * scale;
        for (int i = 0; top < height; i++, top += 96 * scale) {
            batch.draw(atlas, 0, top, width, 96 * scale, x, y, 240, 96, false, i % 2 == 0);
        }
        for (int i = 0; bottom > 0; i++) {
            bottom -= 144 * scale;
            batch.draw(atlas, 0, bottom, width, 144 * scale, x, y + 176, 240, 144, false, i % 2 == 0);
        }
    }

    static void runway(SpriteBatch batch, Texture carrier, float center, float bottom, float scale) {
        if (scale <= 0) return;
        // Extend the two outer rails and repeat the straight deck panels
        // independently, so the angled yellow markings don't form a zigzag.
        float unit = scale / 2;
        float left = center - 300 * unit;
        // Shape 889 has a shadow-only strip below its last solid row (639).
        bottom += 80 * unit;
        batch.setColor(Color.WHITE);
        for (int i = 0; bottom > 0; i++) {
            bottom -= 128 * unit;
            boolean flip = i % 2 == 0;
            batch.draw(carrier, left, bottom, 144 * unit, 128 * unit, 0, 512, 144, 128, false, flip);
            for (int lane = 0; lane < 4; lane++) {
                batch.draw(carrier, left + (144 + lane * 78) * unit, bottom, 78 * unit, 128 * unit,
                        144, 512, 78, 128, false, flip);
            }
            batch.draw(carrier, left + 456 * unit, bottom, 144 * unit, 128 * unit,
                    456, 512, 144, 128, false, flip);
        }
    }
}
