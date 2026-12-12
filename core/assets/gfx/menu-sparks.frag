#ifdef GL_ES
precision mediump float;
#endif
uniform sampler2D u_texture;
varying vec2 v_stage;
varying vec2 v_uv;
varying vec4 v_tint;

void main() {
    if (min(v_stage.x, v_stage.y) < 0.0 || max(v_stage.x, v_stage.y) > 1.0) discard;
    vec4 pixel = texture2D(u_texture, v_uv);
    gl_FragColor = vec4(pixel.rgb * v_tint.r + v_tint.gbg, pixel.a * v_tint.a);
}
