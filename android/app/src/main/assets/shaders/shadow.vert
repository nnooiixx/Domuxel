#version 300 es
layout(location = 0) in vec3 position;
uniform mat4 sunView;
out float height;
void main() {
  height = position.z;
  gl_Position = sunView * vec4(position, 1.0);
}
