#version 300 es
precision mediump float;
uniform sampler2D image;
uniform vec2 dir; // one step, in texture coordinates
in vec2 uv;
out vec4 color;
void main() {
  vec3 c = texture(image, uv).rgb * 0.1964826;
  c += (texture(image, uv + dir * 1.4117647).rgb + texture(image, uv - dir * 1.4117647).rgb) * 0.2969069;
  c += (texture(image, uv + dir * 3.2941176).rgb + texture(image, uv - dir * 3.2941176).rgb) * 0.0944704;
  c += (texture(image, uv + dir * 5.1764706).rgb + texture(image, uv - dir * 5.1764706).rgb) * 0.0103814;
  color = vec4(c, 1.0);
}
