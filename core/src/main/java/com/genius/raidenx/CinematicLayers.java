package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.graphics.glutils.FrameBuffer;
import com.badlogic.gdx.graphics.glutils.ShaderProgram;
import com.badlogic.gdx.utils.BufferUtils;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.GdxRuntimeException;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.Map;

/** Shared child images plus the ordered display lists from prepare_cinematics.py. */
final class CinematicLayers implements Disposable {
    private final Map<Integer, Texture> pages = new HashMap<>();
    private final IntBuffer binding = BufferUtils.newIntBuffer(1);
    private final IntBuffer viewport = BufferUtils.newIntBuffer(4);
    private final ShaderProgram shader;
    private final SpriteBatch painter;
    private final FrameBuffer target;
    private final TextureRegion region;
    private final Layer[][] frames;
    private final boolean menu;
    private int lastFrame = -1;

    CinematicLayers(String file, int height) {
        try (DataInputStream in = new DataInputStream(Gdx.files.internal(file).read(32768))) {
            if (in.readInt() != 0x52583031) throw new IOException("Unsupported cinematic " + file);
            menu = in.readUnsignedShort() == 1188;
            frames = new Layer[in.readUnsignedShort()][];
            Layer[] layers = new Layer[in.readUnsignedShort()];
            for (int i = 0; i < layers.length; i++) layers[i] = new Layer(in, pages);
            for (int f = 0; f < frames.length; f++) {
                frames[f] = new Layer[in.readUnsignedByte()];
                for (int j = 0; j < frames[f].length; j++) frames[f][j] = layers[in.readUnsignedShort()];
            }
        } catch (IOException e) {
            throw new GdxRuntimeException("Cannot read " + file, e);
        }
        shader = new ShaderProgram(Gdx.files.internal("gfx/cinema.vert"), Gdx.files.internal("gfx/cinema.frag"));
        if (!shader.isCompiled()) throw new GdxRuntimeException(shader.getLog());
        painter = new SpriteBatch(128, shader);
        // Bottom of the framebuffer is the first row read by the caller's texture region.
        painter.getProjectionMatrix().setToOrtho2D(0, menu ? -160 : 0, 300, height);
        painter.setBlendFunctionSeparate(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA,
                GL20.GL_ONE, GL20.GL_ONE_MINUS_SRC_ALPHA);
        Gdx.gl.glGetIntegerv(GL20.GL_FRAMEBUFFER_BINDING, binding);
        target = new FrameBuffer(Pixmap.Format.RGBA8888, 300, height, false);
        Gdx.gl.glBindFramebuffer(GL20.GL_FRAMEBUFFER, binding.get(0));
        region = new TextureRegion(target.getColorBufferTexture());
    }

    TextureRegion atFrame(int frame) {
        // Android can recreate the framebuffer attachment while the animation is paused.
        if (region.getTexture() != target.getColorBufferTexture()) {
            region.setRegion(target.getColorBufferTexture());
            lastFrame = -1;
        }
        if (frame == lastFrame) return region;
        // Preserve an enclosing offscreen render as well as the normal Android backbuffer.
        GL20 gl = Gdx.gl;
        gl.glGetIntegerv(GL20.GL_FRAMEBUFFER_BINDING, binding);
        gl.glGetIntegerv(GL20.GL_VIEWPORT, viewport);
        target.begin();
        try {
            gl.glClearColor(0, 0, 0, menu ? 1 : 0);
            gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
            painter.begin();
            shader.setUniformf("u_gain", menu ? .5f : 1f);
            Layer prev = null;
            for (Layer layer : frames[frame]) {
                if (prev == null || !layer.sameBias(prev)) {
                    painter.flush();
                    shader.setUniformf("u_bias", layer.r, layer.g, layer.b);
                    shader.setUniformf("u_matte", layer.side, layer.edge);
                }
                painter.draw(layer.texture, layer.vertices, 0, 20);
                prev = layer;
            }
            painter.end();
            lastFrame = frame;
        } finally {
            gl.glBindFramebuffer(GL20.GL_FRAMEBUFFER, binding.get(0));
            gl.glViewport(viewport.get(0), viewport.get(1), viewport.get(2), viewport.get(3));
        }
        return region;
    }

    private static final class Layer {
        final Texture texture;
        final float[] vertices = new float[20];
        final float r, g, b, side, edge;

        Layer(DataInputStream in, Map<Integer, Texture> pages) throws IOException {
            texture = pages.computeIfAbsent(in.readUnsignedByte(), page -> {
                Texture atlas = new Texture(Gdx.files.internal("gfx/cinema-" + page + ".png"));
                atlas.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
                return atlas;
            });
            float u = (float) in.readUnsignedShort() / texture.getWidth();
            float v = (float) in.readUnsignedShort() / texture.getHeight();
            float u2 = u + (float) in.readUnsignedShort() / texture.getWidth();
            float v2 = v + (float) in.readUnsignedShort() / texture.getHeight();
            float x = in.readFloat(), y = in.readFloat(), ax = in.readFloat(), ay = in.readFloat();
            float bx = in.readFloat(), by = in.readFloat();
            float color = com.badlogic.gdx.graphics.Color.toFloatBits(in.readShort() / 256f,
                    in.readShort() / 256f, in.readShort() / 256f, in.readShort() / 256f);
            r = in.readShort() / 255f;
            g = in.readShort() / 255f;
            b = in.readShort() / 255f;
            side = in.readByte();
            edge = in.readFloat();
            vertex(0, x, y, color, u, v);
            vertex(5, x + bx, y + by, color, u, v2);
            vertex(10, x + ax + bx, y + ay + by, color, u2, v2);
            vertex(15, x + ax, y + ay, color, u2, v);
        }

        boolean sameBias(Layer other) {
            return r == other.r && g == other.g && b == other.b && side == other.side && edge == other.edge;
        }

        void vertex(int index, float x, float y, float color, float u, float v) {
            vertices[index] = x;
            vertices[index + 1] = y;
            vertices[index + 2] = color;
            vertices[index + 3] = u;
            vertices[index + 4] = v;
        }
    }

    @Override public void dispose() {
        target.dispose();
        painter.dispose();
        shader.dispose();
        for (Texture atlas : pages.values()) atlas.dispose();
    }
}
