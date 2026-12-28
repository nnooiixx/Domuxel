#version 300 es
precision mediump float;
// Fills the section of whatever the cutting plane goes through.
uniform vec3 cap;
in vec2 away;
out vec4 color;
void main() { color = vec4(cap, 1.0); }
