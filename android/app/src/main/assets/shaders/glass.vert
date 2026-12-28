#version 300 es
uniform vec4 box;     // centre and half size, in pixels, y down
uniform vec2 screen;
uniform float margin;
out vec2 p;
void main() {
  vec2 corner = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0;
  p = corner * (box.zw + margin);
  vec2 q = (box.xy + p) / screen;
  gl_Position = vec4(q.x * 2.0 - 1.0, 1.0 - q.y * 2.0, 0.0, 1.0);
}
