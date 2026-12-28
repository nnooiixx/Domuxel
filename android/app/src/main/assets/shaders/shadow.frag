#version 300 es
precision mediump float;
uniform float cut;
in float height;
void main() { if (height > cut) discard; }
