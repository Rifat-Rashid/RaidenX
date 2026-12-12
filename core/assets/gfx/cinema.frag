#ifdef GL_ES
precision mediump float;
#endif
uniform sampler2D u_texture;
uniform vec3 u_bias;
uniform float u_gain;
uniform vec2 u_matte;
varying vec4 v_color;
varying vec2 v_uv;
varying vec2 v_stage;

void main() {
    if (u_matte.x != 0.0 && (v_stage.y < 0.0 || v_stage.y >= 350.0 ||
        u_matte.x * (v_stage.x - v_stage.y * (6000.0/6999.0) - u_matte.y) > 0.0)) discard;
    vec4 source = texture2D(u_texture, v_uv) * v_color;
    gl_FragColor = vec4(clamp(source.rgb * u_gain + u_bias, 0.0, 1.0), source.a);
}
