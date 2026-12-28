#version 300 es
uniform mat4 camera;
uniform mat4 sunView;
uniform vec4 disc; // centre x, y, height, radius
out vec4 sunSpace;
out vec2 away;
void main() {
  vec2 corner = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0;
  vec4 p = vec4(disc.xy + corner * disc.w, disc.z, 1.0);
  away = corner;
  sunSpace = sunView * p;
  gl_Position = camera * p;
}
