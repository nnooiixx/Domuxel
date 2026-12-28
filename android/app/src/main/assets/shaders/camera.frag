#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
uniform samplerExternalOES image;
in vec2 v;
out vec4 color;
void main() { color = vec4(texture(image, v).rgb, 1.0); }
