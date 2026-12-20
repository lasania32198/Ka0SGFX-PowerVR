#version 450
layout(push_constant) uniform PC { int base; int pad; float layer; float time; } pc;
layout(location = 0) out vec2 vuv;
const vec2 C[6] = vec2[6](vec2(-1.0, -1.0), vec2(1.0, -1.0), vec2(1.0, 1.0),
                          vec2(-1.0, -1.0), vec2(1.0, 1.0), vec2(-1.0, 1.0));
void main() {
    float fi = float(pc.base + gl_InstanceIndex);
    vec2 center = vec2(fract(fi * 0.6180339), fract(fi * 0.7548776)) * 2.0 - 1.0;
    vec2 c = C[gl_VertexIndex];
    vuv = c * 0.5 + 0.5;
    gl_Position = vec4(center + c * 0.012, 0.0, 1.0);
}
