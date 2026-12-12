attribute vec4 a_position;
attribute vec4 a_color;
attribute vec2 a_texCoord0;
uniform mat4 u_projTrans;
uniform vec4 u_bounds;
varying vec2 v_stage;
varying vec2 v_uv;
varying vec4 v_tint;

void main() {
    v_stage = (a_position.xy - u_bounds.xy) * u_bounds.zw;
    v_uv = a_texCoord0;
    // Flash uses 8.8 multipliers. SpriteBatch reserves one packed alpha bit.
    v_tint = a_color;
    if (v_tint.r < 1.0) v_tint.r *= 255.0 / 256.0;
    v_tint.a *= 255.0 / 254.0;
    gl_Position = u_projTrans * a_position;
}
