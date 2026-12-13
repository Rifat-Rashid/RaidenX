package com.badlogic.gdx.graphics.g2d;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Mesh;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.VertexAttribute;
import com.badlogic.gdx.graphics.glutils.ShaderProgram;
import com.badlogic.gdx.utils.BufferUtils;
import java.nio.IntBuffer;
import java.util.Arrays;

/**
 * Keep Flash painter order while submitting sprites from several textures together.
 * This class lives alongside SpriteBatch for access to its package-private vertex
 * buffer in libGDX 1.14.2. All transforms, UVs and packed tints still come from
 * SpriteBatch. Only the gameplay pass uses the extra texture coordinate.
 */
public final class RaidenSpriteBatch extends SpriteBatch {
    private static final int CAPACITY = 1000;
    private static final int[] EXTRA_UNITS = {1, 2, 3, 4, 5, 6, 7};
    private static final int SLOTS = EXTRA_UNITS.length + 1;
    private final Texture[] textures = new Texture[SLOTS];
    private ShaderProgram program;
    private Mesh mesh;
    private float[] packed;
    private int textureCount, copied, written;

    public RaidenSpriteBatch(boolean enable) {
        super(CAPACITY);
        if (!enable) return;
        IntBuffer units = BufferUtils.newIntBuffer(1);
        Gdx.gl.glGetIntegerv(GL20.GL_MAX_TEXTURE_IMAGE_UNITS, units);
        if (units.get(0) < SLOTS) return;
        ShaderProgram candidate = new ShaderProgram(VERTEX, fragmentShader());
        // Some ES drivers enumerate a sampler array by its base name. Resolve the
        // first element explicitly so a missing uniform cannot silently sample unit 0.
        if (!candidate.isCompiled() || candidate.fetchUniformLocation("u_pages[0]", false) < 0) {
            Gdx.app.log("RaidenX", "Using standard sprite batch: " + candidate.getLog());
            candidate.dispose();
            return;
        }
        program = candidate;
        // The third position component selects a texture. The shader keeps depth at zero.
        packed = new float[CAPACITY * 4 * 6];
        mesh = new Mesh(false, CAPACITY * 4, CAPACITY * 6, VertexAttribute.Position(),
                VertexAttribute.ColorPacked(), VertexAttribute.TexCoords(0));
        short[] indices = new short[CAPACITY * 6];
        for (int i = 0, v = 0; i < indices.length; i += 6, v += 4) {
            indices[i] = indices[i + 5] = (short) v;
            indices[i + 1] = (short) (v + 1);
            indices[i + 2] = indices[i + 3] = (short) (v + 2);
            indices[i + 4] = (short) (v + 3);
        }
        mesh.setIndices(indices);
    }

    public void beginSprites() {
        if (program != null) setShader(program);
        begin();
    }

    @Override public void end() {
        super.end();
        if (getShader() == program) setShader(null);
    }

    @Override protected void setupMatrices() {
        super.setupMatrices();
        if (getShader() == program) {
            Gdx.gl.glUniform1iv(program.getUniformLocation("u_pages[0]"), EXTRA_UNITS.length, EXTRA_UNITS, 0);
        }
    }

    @Override protected void switchTexture(Texture texture) {
        if (getShader() != program) {
            super.switchTexture(texture);
            return;
        }
        if (idx == vertices.length) flush();
        else copyRun();
        lastTexture = texture;
        invTexWidth = 1f / texture.getWidth();
        invTexHeight = 1f / texture.getHeight();
    }

    // SpriteBatch's bulk draw assumes switching textures always empties its buffer.
    @Override public void draw(Texture texture, float[] data, int offset, int count) {
        if (getShader() == program && count > vertices.length - idx) flush();
        super.draw(texture, data, offset, count);
    }

    private void copyRun() {
        if (copied == idx) return;
        int slot = 0;
        while (slot < textureCount && textures[slot] != lastTexture) slot++;
        if (slot == SLOTS) {
            submit();
            slot = 0;
        }
        if (slot == textureCount) textures[textureCount++] = lastTexture;
        for (int i = copied; i < idx; i += 5) {
            packed[written++] = vertices[i];
            packed[written++] = vertices[i + 1];
            packed[written++] = slot;
            packed[written++] = vertices[i + 2];
            packed[written++] = vertices[i + 3];
            packed[written++] = vertices[i + 4];
        }
        copied = idx;
    }

    @Override public void flush() {
        if (getShader() != program) {
            super.flush();
            return;
        }
        if (idx == 0) return;
        copyRun();
        submit();
        copied = idx = 0;
    }

    private void submit() {
        // Bind at submission because lazy texture creation can change GL bindings.
        // Finish on unit zero for libGDX's single-texture batches and texture uploads.
        for (int slot = textureCount - 1; slot >= 0; slot--) textures[slot].bind(slot);
        mesh.setVertices(packed, 0, written);
        if (isBlendingEnabled()) {
            Gdx.gl.glEnable(GL20.GL_BLEND);
            if (getBlendSrcFunc() != -1) Gdx.gl.glBlendFuncSeparate(getBlendSrcFunc(), getBlendDstFunc(),
                    getBlendSrcFuncAlpha(), getBlendDstFuncAlpha());
        } else {
            Gdx.gl.glDisable(GL20.GL_BLEND);
        }
        int sprites = written / 24;
        mesh.render(program, GL20.GL_TRIANGLES, 0, sprites * 6);
        renderCalls++;
        totalRenderCalls++;
        maxSpritesInBatch = Math.max(maxSpritesInBatch, sprites);
        Arrays.fill(textures, 0, textureCount, null);
        written = textureCount = 0;
    }

    @Override public void dispose() {
        if (mesh != null) mesh.dispose();
        if (program != null) program.dispose();
        super.dispose();
    }

    private static final String VERTEX =
            "attribute vec3 a_position; attribute vec4 a_color; attribute vec2 a_texCoord0;\n"
            + "uniform mat4 u_projTrans; varying vec4 v_color; varying vec2 v_uv; varying float v_slot;\n"
            + "void main() { v_color = a_color; v_color.a *= 255.0/254.0; v_uv = a_texCoord0;\n"
            + "v_slot = a_position.z; gl_Position = u_projTrans * vec4(a_position.xy, 0.0, 1.0); }";

    private static String fragmentShader() {
        // ES 2.0 requires constant sampler indices, even when a quad has just one slot.
        StringBuilder code = new StringBuilder("#ifdef GL_ES\nprecision mediump float;\n"
                + "varying lowp vec4 v_color;\n#else\nvarying vec4 v_color;\n#endif\n"
                + "varying vec2 v_uv; varying float v_slot; uniform sampler2D u_texture;\n"
                + "uniform sampler2D u_pages[" + (SLOTS - 1) + "];\nvoid main() {\n"
                + "if (v_slot < 0.5) gl_FragColor = v_color * texture2D(u_texture, v_uv);\n");
        for (int i = 1; i < SLOTS; i++) {
            code.append("else ");
            if (i < SLOTS - 1) code.append("if (v_slot < ").append(i).append(".5) ");
            code.append("gl_FragColor = v_color * texture2D(u_pages[").append(i - 1).append("], v_uv);\n");
        }
        return code.append("}").toString();
    }
}
