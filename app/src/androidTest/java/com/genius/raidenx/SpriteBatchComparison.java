package com.genius.raidenx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.RaidenSpriteBatch;
import com.badlogic.gdx.graphics.g2d.Sprite;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.FrameBuffer;
import com.badlogic.gdx.math.Matrix4;
import com.genius.raidenx.sim.GameSimulation;

final class SpriteBatchComparison {
    interface Draw { void render(boolean multi); }

    static void battle(GameRenderer scene, GameSimulation game, SpriteBatch batch) {
        compare(batch, Gdx.graphics.getBackBufferWidth(), Gdx.graphics.getBackBufferHeight(),
                multi -> scene.drawRun(game, Texture.TextureFilter.Linear, multi));
    }

    static void overlapAndLimits() {
        RaidenSpriteBatch batch = new RaidenSpriteBatch(true);
        Pixmap pixels = new Pixmap(8, 8, Pixmap.Format.RGBA8888);
        Texture[] textures = new Texture[10];
        try {
            for (int i = 0; i < textures.length; i++) {
                pixels.setColor(i / 10f, 1 - i / 10f, .5f, .8f);
                pixels.fill();
                pixels.setColor(.9f, .25f, .6f, .5f);
                pixels.fillTriangle(0, 0, 7, 1, 3, 7);
                textures[i] = new Texture(pixels);
            }
            batch.getProjectionMatrix().setToOrtho2D(0, 0, 128, 128);
            compare(batch, 128, 128, multi -> {
                if (multi) batch.beginSprites();
                else batch.begin();
                // Back-to-front alpha, reused textures, and more pages than available slots.
                for (int i = 0; i < 30; i++) {
                    batch.setColor(.8f, .65f, 1, .4f);
                    batch.draw(textures[i % 10], 2 * i, i, 20, 20, 40, 40, 1, 1, 13 * i,
                            0, 0, 8, 8, false, false);
                }
                batch.setColor(1, 1, 1, 1);
                batch.setTransformMatrix(new Matrix4().setToTranslation(2, 4, 0));
                batch.disableBlending();
                for (int i = 0; i < 1001; i++) batch.draw(textures[i % 2], i % 100, 80 + i / 100, 1, 1);
                batch.enableBlending();
                Sprite sprite = new Sprite(textures[3]);
                sprite.setBounds(8, 44, 21, 24);
                sprite.draw(batch);
                batch.setTransformMatrix(new Matrix4());
                batch.end();
                batch.begin();
                batch.draw(textures[1], 64, 74);
                batch.end();
            });
        } finally {
            for (Texture texture : textures) if (texture != null) texture.dispose();
            pixels.dispose();
            batch.dispose();
        }
    }

    private static void compare(SpriteBatch batch, int width, int height, Draw draw) {
        FrameBuffer target = new FrameBuffer(Pixmap.Format.RGBA8888, width, height, false);
        Pixmap[] frames = new Pixmap[2];
        int[] calls = new int[2];
        target.begin();
        try {
            for (int pass = 0; pass < 2; pass++) {
                Gdx.gl.glClearColor(0, 0, 0, 1);
                Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
                int start = batch.totalRenderCalls;
                draw.render(pass == 1);
                calls[pass] = batch.totalRenderCalls - start;
                assertTrue("Expected visible draws", calls[pass] > 0);
                frames[pass] = Pixmap.createFromFrameBuffer(0, 0, width, height);
                assertEquals(GL20.GL_NO_ERROR, Gdx.gl.glGetError());
            }
            assertTrue("Expected fewer calls, got " + calls[0] + " -> " + calls[1], calls[1] < calls[0]);
            assertTrue("Batched and original RGBA frames differ",
                    frames[0].getPixels().equals(frames[1].getPixels()));
        } finally {
            target.end();
            target.dispose();
            for (Pixmap frame : frames) if (frame != null) frame.dispose();
        }
    }
}
