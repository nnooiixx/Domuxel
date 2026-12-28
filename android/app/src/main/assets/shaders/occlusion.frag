#version 300 es
precision highp float;
// Ambient occlusion: corners and contacts get less light from the sky.
uniform highp sampler2D depths;
uniform vec4 lens;  // 1/projection x, 1/projection y, near, far
in vec2 uv;
out vec4 color;
vec3 at(vec2 q) {
  // Read and place the point at the same pixel centre, or flat walls get stripes.
  vec2 size = vec2(textureSize(depths, 0));
  q = (floor(q * size) + 0.5) / size;
  float d = texture(depths, q).r * 2.0 - 1.0;
  float z = 2.0 * lens.z * lens.w / (lens.w + lens.z - d * (lens.w - lens.z));
  return vec3((q * 2.0 - 1.0) * lens.xy * z, -z);
}
void main() {
  if (texture(depths, uv).r > 0.99999) { color = vec4(1.0); return; }
  vec3 p = at(uv);
  vec2 e = 1.0 / vec2(textureSize(depths, 0));
  // The flatter side of each pair, so that normals stay right along edges.
  vec3 l = p - at(uv - vec2(e.x, 0.0)), r = at(uv + vec2(e.x, 0.0)) - p;
  vec3 b = p - at(uv - vec2(0.0, e.y)), t = at(uv + vec2(0.0, e.y)) - p;
  vec3 n = normalize(cross(abs(l.z) < abs(r.z) ? l : r, abs(b.z) < abs(t.z) ? b : t));
  const float reach = 0.55;
  vec2 radius = min(reach / (-p.z * lens.xy) * 0.5, vec2(0.12));
  // Sixteen directions in 4x4 tiles: the 4x4 average of compose.frag removes them exactly.
  ivec2 t4 = ivec2(gl_FragCoord.xy) & 3;
  float turn = float(((t4.x * 4 + t4.y) * 7) & 15) * 0.3927;
  float dark = 0.0;
  for (int i = 0; i < 14; i++) {
    float a = float(i) * 2.399963 + turn;
    float s = (float(i) + 0.6) / 14.0;
    vec3 d = at(uv + vec2(cos(a), sin(a)) * s * radius) - p;
    float m = dot(d, d);
    dark += max(dot(d, n) - 0.012, 0.0) / (m + 0.02) * smoothstep(reach * reach * 1.6, 0.0, m) * 0.42;
  }
  color = vec4(clamp(1.0 - dark * 1.5 / 14.0 * 2.0, 0.0, 1.0));
}
