#version 450
layout(push_constant) uniform PC { mat4 vp; } pc;
layout(location = 0) out vec3 vcol;
const vec3 CORNER[8] = vec3[8](vec3(0.0,0.0,0.0), vec3(1.0,0.0,0.0), vec3(0.0,1.0,0.0), vec3(1.0,1.0,0.0),
                                    vec3(0.0,0.0,1.0), vec3(1.0,0.0,1.0), vec3(0.0,1.0,1.0), vec3(1.0,1.0,1.0));
const int IDX[36] = int[36](0,2,1, 1,2,3,  4,5,6, 5,7,6,  0,4,2, 4,6,2,
                            1,3,5, 3,7,5,  0,1,4, 1,5,4,  2,6,3, 3,6,7);
const vec3 NRM[6] = vec3[6](vec3(0.0,0.0,-1.0), vec3(0.0,0.0,1.0), vec3(-1.0,0.0,0.0),
                            vec3(1.0,0.0,0.0), vec3(0.0,-1.0,0.0), vec3(0.0,1.0,0.0));
void main() {
    int cube = gl_VertexIndex / 36;
    int v = gl_VertexIndex % 36;
    int gx = cube % 48;
    int gz = cube / 48;
    float h = float((gx * 7 + gz * 13 + (gx * gz) % 11) % 9) / 2.0;
    vec3 p = CORNER[IDX[v]] + vec3(float(gx), h, float(gz));
    vec3 n = NRM[v / 6];
    float l = 0.35 + 0.65 * max(dot(n, normalize(vec3(0.4, 1.0, 0.3))), 0.0);
    vcol = vec3(0.25 + 0.08 * h, 0.55, 0.25) * l;
    gl_Position = pc.vp * vec4(p, 1.0);
    // OpenGL-style clip space -> Vulkan (y down, z 0..1)
    gl_Position.y = -gl_Position.y;
    gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;
}
