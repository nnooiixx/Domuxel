#version 300 es
precision highp float;
precision highp sampler2DShadow;
uniform sampler2DShadow shadows;
uniform vec3 eye;
uniform vec3 sun;
uniform float cut;     // nothing is drawn above this height
uniform vec3 accent;
in vec3 world;
in vec3 up;
in vec4 base;
in vec4 sunSpace;
flat in float kind;
out vec4 color;

float hash(vec2 p) {
  p = fract(p * vec2(123.34, 456.21));
  p += dot(p, p + 45.32);
  return fract(p.x * p.y);
}
float noise(vec2 p) {
  vec2 i = floor(p), f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  return mix(mix(hash(i), hash(i + vec2(1, 0)), f.x), mix(hash(i + vec2(0, 1)), hash(i + vec2(1, 1)), f.x), f.y);
}
float cloud(vec2 p) { return noise(p) * 0.55 + noise(p * 2.3) * 0.3 + noise(p * 5.1) * 0.15; }

// 1 on the joints of a grid. Fades out instead of flickering when seen from afar.
float joint(vec2 cell, vec2 size, float width) {
  vec2 d = min(cell, 1.0 - cell) * size;
  vec2 w = fwidth(world.xy) + fwidth(world.zz);
  float blur = max(max(w.x, w.y), 0.0005);
  float line = 1.0 - smoothstep(width - blur, width + blur, min(d.x, d.y));
  return line * clamp(width * 3.0 / blur, 0.0, 1.0);
}
// Rows of blocks, each row shifted.
vec3 blocks(vec2 p, vec2 size, float shift, float width) {
  float row = floor(p.y / size.y);
  p.x += size.x * fract(row * shift);
  vec2 id = vec2(floor(p.x / size.x), row);
  vec2 cell = fract(p / size);
  return vec3(hash(id + 7.0), hash(id + 31.0), joint(cell, size, width));
}

float sunlight(float facing) {
  vec3 p = sunSpace.xyz / sunSpace.w * 0.5 + 0.5;
  if (p.x < 0.0 || p.y < 0.0 || p.x > 1.0 || p.y > 1.0) return 1.0;
  vec2 px = 1.6 / vec2(textureSize(shadows, 0));
  float bias = mix(0.0020, 0.0006, facing);
  float turn = hash(gl_FragCoord.xy) * 6.283;
  mat2 r = mat2(cos(turn), sin(turn), -sin(turn), cos(turn));
  float lit = 0.0;
  for (int i = 0; i < 12; i++) {
    float a = float(i) * 2.399963;
    vec2 o = r * vec2(cos(a), sin(a)) * sqrt((float(i) + 0.5) / 12.0) * 2.2;
    lit += texture(shadows, vec3(p.xy + o * px, p.z - bias));
  }
  return lit / 12.0;
}

void main() {
  if (world.z > cut) discard;
  float k = mod(kind, 100.0);
  bool chosen = kind >= 100.0;
  bool glass = abs(k - 8.0) < 0.5;
  vec3 n = normalize(up);
  vec3 v = normalize(eye - world);
  vec3 c = pow(base.rgb, vec3(2.2));
  float gloss = 0.0;
  bool flatFace = abs(n.z) > 0.5;
  vec2 p = flatFace ? world.xy : vec2(dot(world.xy, vec2(-n.y, n.x)), world.z);
  if (k == 1.0) {
    vec3 b = blocks(p.yx, vec2(1.3, 0.14), 0.37, 0.0012);
    float grain = noise(vec2(p.y * 3.0 + b.x * 50.0, p.x * 90.0)) * 0.6 + noise(vec2(p.y * 9.0, p.x * 220.0)) * 0.4;
    c *= (0.80 + 0.34 * b.x) * (0.90 + 0.18 * grain) * (1.0 - 0.55 * b.z);
    gloss = 0.25;
  } else if (k == 2.0) {
    vec3 b = blocks(p, flatFace ? vec2(0.45) : vec2(0.2), 0.0, 0.002);
    c *= (0.95 + 0.08 * b.x) * (0.96 + 0.06 * cloud(p * 3.0 + b.y * 9.0));
    c = mix(c, c * 0.62, b.z);
    gloss = 0.5 * (1.0 - b.z);
  } else if (k == 3.0) {
    vec3 b = blocks(p, vec2(0.22, 0.072), 0.5, 0.0045);
    c *= (0.72 + 0.5 * b.x) * (0.85 + 0.3 * noise(p * 70.0));
    c = mix(c, vec3(0.52, 0.48, 0.43), b.z);
  } else if (k == 4.0) {
    c *= 0.84 + 0.2 * noise(p * 160.0) + 0.12 * noise(p * 14.0);
  } else if (k == 5.0) {
    c *= 0.82 + 0.34 * cloud(p * 2.4);
  } else if (k == 6.0) {
    vec3 b = blocks(p, vec2(0.52, 0.26), 0.43, 0.004);
    c *= (0.80 + 0.32 * b.x) * (0.84 + 0.32 * cloud(p * 7.0));
    c = mix(c, c * 0.6, b.z);
  } else if (k == 7.0) {
    vec2 q = abs(n.z) > 0.5 ? p : p.yx;
    c *= 0.84 + 0.22 * noise(vec2(q.x * 2.5, q.y * 55.0)) + 0.10 * noise(vec2(q.x * 8.0, q.y * 170.0));
    gloss = 0.15;
  } else if (k == 9.0) {
    gloss = 0.9;
  }
  float facing = max(dot(n, sun), 0.0);
  float light = facing > 0.0 ? sunlight(facing) : 0.0;
  vec3 h = normalize(sun + v);
  float rim = pow(1.0 - max(dot(n, v), 0.0), 5.0);
  vec3 sky = mix(vec3(0.42, 0.40, 0.38), vec3(0.60, 0.68, 0.80), 0.5 + 0.5 * n.z);
  vec3 lit = c * (sky * 0.86 + vec3(1.0, 0.94, 0.84) * facing * light * 1.45);
  lit += gloss * (pow(max(dot(n, h), 0.0), 48.0) * light * 0.45 + rim * 0.30 * sky);
  if (k == 10.0) lit = c * 1.15;
  float alpha = base.a;
  if (glass) {
    lit = c * 0.55 + rim * 0.9 + pow(max(dot(n, h), 0.0), 160.0) * light;
    alpha = clamp(alpha + rim * 0.6, 0.0, 0.9);
  }
  if (chosen) lit = mix(lit, pow(accent, vec3(2.2)), 0.8) * (0.55 + 0.45 * facing * light);
  // Filmic curve, then sRGB.
  lit = lit * (2.51 * lit + 0.03) / (lit * (2.43 * lit + 0.59) + 0.14);
  color = vec4(pow(clamp(lit, 0.0, 1.0), vec3(1.0 / 2.2)), chosen ? max(alpha, 0.75) : alpha);
}
