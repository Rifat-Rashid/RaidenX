package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Disposable;

/** Transparent flight HUD. All positions come from the same layout as GameInput. */
final class FlightControls implements Disposable {
    private static final Color IVORY = Color.valueOf("FFF8DF");
    private static final Color AMBER = Color.valueOf("FFCC44");
    private final Texture sheet = new Texture(Gdx.files.internal("gfx/flight-controls.png"), true);
    private final TextureRegion ring, ticks, arrow, thumb, bomb, fire, pause;
    private final SpriteBatch batch;
    private final ViewportLayout layout;
    private float height;
    private float shipX;
    private float shipY;

    FlightControls(SpriteBatch batch, ViewportLayout layout) {
        this.batch = batch;
        this.layout = layout;
        sheet.setFilter(Texture.TextureFilter.MipMapLinearLinear, Texture.TextureFilter.Linear);
        TextureRegion[][] icons = TextureRegion.split(sheet, sheet.getWidth() / 4, sheet.getHeight() / 2);
        ring = icons[0][0];
        ticks = icons[0][1];
        arrow = icons[0][2];
        thumb = icons[0][3];
        bomb = icons[1][0];
        fire = icons[1][1];
        pause = icons[1][2];
    }

    void draw(GameInput input, float screenHeight, float jetX, float jetY, boolean flying) {
        height = screenHeight;
        shipX = jetX;
        shipY = jetY;
        batch.begin();
        if (flying) {
            drawPad(input.axisX(), input.axisY());
            button(layout.bomb, bomb, input.isBombing(), true);
            button(layout.fire, fire, input.isFiring(), true);
        }
        button(layout.pause, pause, input.isPressing(RaidenXGame.Action.PAUSE), flying);
        batch.setColor(Color.WHITE);
        batch.end();
    }

    // Keep distant controls legible when the jet is near just one of them.
    private float visibility(float cx, float cy, float radius) {
        float dx = cx - shipX;
        float dy = cy - shipY;
        float distance = (float) Math.sqrt(dx * dx + dy * dy) - radius;
        return 0.22f + 0.78f * MathUtils.clamp(distance / (48 * layout.scale), 0, 1);
    }

    private void drawPad(float dx, float dy) {
        float x = layout.padX, y = layout.padY, r = layout.padRadius;
        float fade = visibility(x, y, r);
        sprite(ring, x, y, r, 0, IVORY, 0.40f * fade);
        sprite(ticks, x, y, r, 0, AMBER, 0.60f * fade);
        float reach = r * 0.63f;
        direction(x, y - reach, r, 0, -dy, fade);
        direction(x - reach, y, r, 90, -dx, fade);
        direction(x, y + reach, r, 180, dy, fade);
        direction(x + reach, y, r, 270, dx, fade);
        float travel = r * 0.38f / Math.max(1f, (float) Math.hypot(dx, dy));
        sprite(thumb, x + dx * travel, y + dy * travel, r * 0.21f, 0,
                AMBER, fade * (dx == 0 && dy == 0 ? 0.55f : 0.91f));
    }

    private void direction(float x, float y, float r, float angle, float axis, float fade) {
        boolean active = axis > GameInput.DEAD_ZONE;
        sprite(arrow, x, y, r, angle, active ? Color.YELLOW : IVORY, fade * (active ? 0.93f : 0.55f));
    }

    private void button(Rectangle bounds, TextureRegion symbol, boolean pressed, boolean flying) {
        float r = bounds.width * 0.5f;
        float x = bounds.x + r, y = bounds.y + r;
        float fade = flying ? visibility(x, y, r) : 1;
        Color ink = pressed ? Color.YELLOW : IVORY;
        sprite(ring, x, y, r, 0, ink, fade * (pressed ? 0.80f : 0.43f));
        sprite(ticks, x, y, r, 0, AMBER, fade * (pressed ? 0.95f : 0.68f));
        sprite(symbol, x, y, r * (pressed ? 0.93f : 1), 0, ink, fade * (pressed ? 0.96f : 0.70f));
    }

    private void sprite(TextureRegion image, float x, float y, float radius, float angle, Color tint, float alpha) {
        batch.setColor(tint.r, tint.g, tint.b, alpha);
        batch.draw(image, x - radius, height - y - radius, radius, radius,
                radius * 2, radius * 2, 1, 1, angle);
    }

    @Override public void dispose() { sheet.dispose(); }
}
