#version 300 es
precision highp float;
precision highp sampler2DShadow;
uniform sampler2DShadow shadows;
in vec4 sunSpace;
in vec2 away;
out vec4 color;
void main() {
  vec3 p = sunSpace.xyz / sunSpace.w * 0.5 + 0.5;
  float lit = 0.0;
  vec2 px = 1.0 / vec2(textureSize(shadows, 0));
  // Wide and soft: the ground is the resting surface of the model.
  for (int x = -3; x <= 3; x++) for (int y = -3; y <= 3; y++)
    lit += texture(shadows, vec3(p.xy + vec2(x, y) * px * 2.2, p.z - 0.001));
  lit /= 49.0;
  if (p.x < 0.0 || p.y < 0.0 || p.x > 1.0 || p.y > 1.0) lit = 1.0;
  float fade = 1.0 - smoothstep(0.55, 1.0, length(away));
  color = vec4(0.02, 0.03, 0.06, (1.0 - lit) * 0.30 * fade);
}
