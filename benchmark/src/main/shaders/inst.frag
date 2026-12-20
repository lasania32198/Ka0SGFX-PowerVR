#version 450
layout(push_constant) uniform PC { int base; int pad; float layer; float time; } pc;
layout(location = 0) in vec2 vuv;
layout(location = 0) out vec4 o;
void main() {
    o = vec4(vuv, 0.5, 1.0);
}
