#version 300 es
layout(location = 0) in vec3 position;
layout(location = 1) in vec3 normal;
layout(location = 2) in vec4 tint;
layout(location = 3) in float finish;
uniform mat4 camera;
uniform mat4 sunView;
out vec3 world;
out vec3 up;
out vec4 base;
out vec4 sunSpace;
flat out float kind;
void main() {
  world = position;
  up = normal;
  base = tint;
  kind = finish;
  // Pushing along the normal hides self-shadowing.
  sunSpace = sunView * vec4(position + normal * 0.02, 1.0);
  gl_Position = camera * vec4(position, 1.0);
}
