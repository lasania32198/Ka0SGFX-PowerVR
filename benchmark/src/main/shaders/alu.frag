#version 450
layout(push_constant) uniform PC { int base; int pad; float layer; float time; } pc;
layout(location = 0) in vec2 uv;
layout(location = 0) out vec4 o;
void main() {
    float x = uv.x * 3.0 + pc.layer;
    for (int i = 0; i < 48; i++) {
        x = sin(x * 1.7 + uv.y) * cos(x * 0.9 + 0.7) + x * 0.5;
    }
    o = vec4(fract(x), fract(x * 1.3), fract(x * 1.7), 1.0);
}
