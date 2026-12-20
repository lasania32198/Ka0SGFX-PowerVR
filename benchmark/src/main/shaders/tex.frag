#version 450
layout(push_constant) uniform PC { int base; int pad; float layer; float time; } pc;
layout(set = 0, binding = 0) uniform sampler2D tex;
layout(location = 0) in vec2 uv;
layout(location = 0) out vec4 o;
void main() {
    vec2 t = uv * (1.0 + pc.layer * 0.5) + vec2(pc.layer * 0.13, pc.time);
    o = vec4(texture(tex, t).rgb, 1.0);
}
