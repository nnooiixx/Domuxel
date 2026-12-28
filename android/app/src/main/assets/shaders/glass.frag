#version 300 es
precision highp float;
// A pane of frosted glass: blurred background, bent at the edges like a lens.
uniform sampler2D blurred;
uniform vec4 box;
uniform vec2 screen;
uniform float radius;
uniform float unit;   // pixels per dp
uniform vec4 tint;
in vec2 p;
out vec4 color;
float shape(vec2 q) {
  vec2 d = abs(q) - box.zw + radius;
  return length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - radius;
}
void main() {
  float d = shape(p);
  float inside = clamp(0.5 - d, 0.0, 1.0);
  float under = exp(-max(shape(p - vec2(0.0, 4.0 * unit)), 0.0) / (7.0 * unit)) * 0.11;
  vec2 e = vec2(1.0, 0.0);
  vec2 n = normalize(vec2(shape(p + e.xy) - shape(p - e.xy), shape(p + e.yx) - shape(p - e.yx)) + 1e-5);
  float edge = clamp(1.0 + d / (14.0 * unit), 0.0, 1.0);
  vec2 q = (box.xy + p - n * edge * edge * edge * 26.0 * unit) / screen;
  vec3 c = texture(blurred, vec2(q.x, 1.0 - q.y)).rgb;
  float grey = dot(c, vec3(0.3, 0.6, 0.1));
  c = mix(vec3(grey), c, 1.45);
  c = mix(c, tint.rgb, tint.a);
  // Light catches the upper left and the lower right rim.
  float rim = smoothstep(-1.6 * unit, -0.4 * unit, d) * inside;
  float side = abs(dot(n, normalize(vec2(-0.6, -0.8))));
  c += rim * (0.06 + 0.34 * side * side);
  color = vec4(mix(vec3(0.0), clamp(c, 0.0, 1.0), inside), max(inside, under));
}
