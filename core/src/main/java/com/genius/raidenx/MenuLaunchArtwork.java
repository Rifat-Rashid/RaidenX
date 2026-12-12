package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Original New Game sparks (1291) and launch mosaic (1340). */
final class MenuLaunchArtwork implements Disposable {
    final Clip confirm;
    final Clip mosaic;
    final Sound cue;

    MenuLaunchArtwork() {
        JsonValue data = new JsonReader().parse(Gdx.files.internal("menu-launch-manifest.json"));
        confirm = new Clip(data.require("confirm"));
        mosaic = new Clip(data.require("mosaic"));
        cue = Gdx.audio.newSound(Gdx.files.internal(data.require("cue").getString("path")));
    }

    void releasePages() {
        confirm.timeline.releasePage();
        mosaic.timeline.releasePage();
    }

    @Override
    public void dispose() {
        confirm.timeline.dispose();
        mosaic.timeline.dispose();
        cue.dispose();
    }

    static final class Clip {
        private final TimelineArtwork timeline;
        private final Rectangle bounds;

        Clip(JsonValue data) {
            timeline = new TimelineArtwork(data);
            JsonValue values = data.require("stage_rect");
            bounds = new Rectangle(values.getFloat(0), values.getFloat(1), values.getFloat(2), values.getFloat(3));
        }

        void draw(SpriteBatch batch, Rectangle area, float scale, float screenHeight, int frame) {
            TextureRegion region = timeline.atFrame(frame);
            if (region == null) return;
            batch.draw(region, area.x + bounds.x * scale,
                    screenHeight - area.y - (bounds.y + bounds.height) * scale,
                    bounds.width * scale, bounds.height * scale);
        }

        void drawPortraitDoors(SpriteBatch batch, float width, float height, int frame) {
            TextureRegion region = timeline.atFrame(frame);
            if (region != null) {
                PortraitLaunch.doors(batch, region.getTexture(), region.getRegionX(), region.getRegionY(), width, height);
            }
        }
    }
}
