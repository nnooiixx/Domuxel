#version 300 es
precision mediump float;
uniform sampler2D image;
uniform sampler2D shade;
in vec2 uv;
out vec4 color;
void main() {
  color = vec4(texture(image, uv).rgb * mix(0.42, 1.0, texture(shade, uv).r), 1.0);
}
