package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Authored Up and Over/Down states for buttons 1085 and 75. */
final class MenuButtonArtwork implements Disposable {
    // Button 75 scales shape 11 about (153.3, 109) on Title, Main, and Game Over.
    static final Rectangle PORTAL_HIT = new Rectangle(34.01f, 95.05f, 194.30f, 24.3f);
    // Button 1090 places shape 11 over the sponsor card on root frames 136–349.
    static final Rectangle SPONSOR_HIT = new Rectangle(71f, 0.1f, 156.01f, 163.8f);
    static final Rectangle CREDIT_HIT = new Rectangle(0, 336, 173, 14);
    static final Rectangle RANKING_PROMO_HIT = new Rectangle(32, 311, 236, 14);

    final Button start;
    final Button portal;

    MenuButtonArtwork() {
        JsonValue data = new JsonReader().parse(Gdx.files.internal("menu-interaction-manifest.json"));
        start = new Button(data.require("start"), true);
        portal = new Button(data.require("portal"), false);
    }

    @Override
    public void dispose() {
        start.timeline.dispose();
        portal.timeline.dispose();
    }

    static final class Button {
        private final TimelineArtwork timeline;
        private final Rectangle placement;
        private final int lastFrame;

        Button(JsonValue data, boolean prefetch) {
            timeline = new TimelineArtwork(data, null, prefetch);
            JsonValue rect = data.require("pixel_rect");
            placement = new Rectangle(rect.getFloat(0) / 2, rect.getFloat(1) / 2,
                    rect.getFloat(2) / 2, rect.getFloat(3) / 2);
            lastFrame = data.require("tiles_by_source_frame").size - 1;
        }

        void draw(SpriteBatch batch, Rectangle area, float scale, float screenHeight, int frame) {
            TextureRegion region = timeline.atFrame(Math.min(frame, lastFrame));
            batch.setColor(1, 1, 1, 1);
            batch.draw(region, area.x + placement.x * scale,
                    screenHeight - area.y - (placement.y + placement.height) * scale,
                    placement.width * scale, placement.height * scale);
        }

        void release() {
            timeline.releasePage();
        }
    }
}
