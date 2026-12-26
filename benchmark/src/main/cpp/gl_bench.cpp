#include "common.h"
#include <EGL/egl.h>
#include <GLES3/gl3.h>

static const char *HDR = "#version 300 es\nprecision highp float;\nprecision highp int;\nprecision highp sampler2D;\n";

static const char *QUAD_VS = R"(
uniform int u_base; uniform float u_layer; uniform float u_time;
out vec2 uv;
const vec2 C[6] = vec2[6](vec2(-1.0, -1.0), vec2(1.0, -1.0), vec2(1.0, 1.0),
                          vec2(-1.0, -1.0), vec2(1.0, 1.0), vec2(-1.0, 1.0));
void main() {
    vec2 p = C[gl_VertexID];
    uv = p * 0.5 + 0.5;
    gl_Position = vec4(p, 0.0, 1.0);
})";

static const char *FILL_FS = R"(
uniform int u_base; uniform float u_layer; uniform float u_time;
in vec2 uv; out vec4 o;
void main() { o = vec4(uv, fract(u_layer * 0.37), 0.06); })";

static const char *ALU_FS = R"(
uniform int u_base; uniform float u_layer; uniform float u_time;
in vec2 uv; out vec4 o;
void main() {
    float x = uv.x * 3.0 + u_layer;
    for (int i = 0; i < 48; i++) {
        x = sin(x * 1.7 + uv.y) * cos(x * 0.9 + 0.7) + x * 0.5;
    }
    o = vec4(fract(x), fract(x * 1.3), fract(x * 1.7), 1.0);
})";

static const char *TEX_FS = R"(
uniform int u_base; uniform float u_layer; uniform float u_time;
uniform sampler2D tex;
in vec2 uv; out vec4 o;
void main() {
    vec2 t = uv * (1.0 + u_layer * 0.5) + vec2(u_layer * 0.13, u_time);
    o = vec4(texture(tex, t).rgb, 1.0);
})";

static const char *INST_VS = R"(
uniform int u_base; uniform float u_layer; uniform float u_time;
out vec2 vuv;
const vec2 C[6] = vec2[6](vec2(-1.0, -1.0), vec2(1.0, -1.0), vec2(1.0, 1.0),
                          vec2(-1.0, -1.0), vec2(1.0, 1.0), vec2(-1.0, 1.0));
void main() {
    float fi = float(u_base + gl_InstanceID);
    vec2 center = vec2(fract(fi * 0.6180339), fract(fi * 0.7548776)) * 2.0 - 1.0;
    vec2 c = C[gl_VertexID];
    vuv = c * 0.5 + 0.5;
    gl_Position = vec4(center + c * 0.012, 0.0, 1.0);
})";

static const char *INST_FS = R"(
uniform int u_base; uniform float u_layer; uniform float u_time;
in vec2 vuv; out vec4 o;
void main() { o = vec4(vuv, 0.5, 1.0); })";


static const char *SCENE_VS = R"(
uniform mat4 u_vp;
out vec3 vcol;
const vec3 CORNER[8] = vec3[8](vec3(0.0,0.0,0.0), vec3(1.0,0.0,0.0), vec3(0.0,1.0,0.0), vec3(1.0,1.0,0.0),
                                    vec3(0.0,0.0,1.0), vec3(1.0,0.0,1.0), vec3(0.0,1.0,1.0), vec3(1.0,1.0,1.0));
const int IDX[36] = int[36](0,2,1, 1,2,3,  4,5,6, 5,7,6,  0,4,2, 4,6,2,
                            1,3,5, 3,7,5,  0,1,4, 1,5,4,  2,6,3, 3,6,7);
const vec3 NRM[6] = vec3[6](vec3(0.0,0.0,-1.0), vec3(0.0,0.0,1.0), vec3(-1.0,0.0,0.0),
                            vec3(1.0,0.0,0.0), vec3(0.0,-1.0,0.0), vec3(0.0,1.0,0.0));
void main() {
    int cube = gl_VertexID / 36;
    int v = gl_VertexID % 36;
    int gx = cube % 48;
    int gz = cube / 48;
    float h = float((gx * 7 + gz * 13 + (gx * gz) % 11) % 9) / 2.0;
    vec3 p = CORNER[IDX[v]] + vec3(float(gx), h, float(gz));
    vec3 n = NRM[v / 6];
    float l = 0.35 + 0.65 * max(dot(n, normalize(vec3(0.4, 1.0, 0.3))), 0.0);
    vcol = vec3(0.25 + 0.08 * h, 0.55, 0.25) * l;
    gl_Position = u_vp * vec4(p, 1.0);
})";

static const char *SCENE_FS = R"(
in vec3 vcol; out vec4 o;
void main() { o = vec4(vcol, 1.0); })";

struct Prog {
    GLuint id = 0;
    GLint base = -1, layer = -1, time = -1;
};

static GLuint compile(GLenum type, const char *body) {
    GLuint s = glCreateShader(type);
    const char *srcs[2] = {HDR, body};
    glShaderSource(s, 2, srcs, nullptr);
    glCompileShader(s);
    GLint ok = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[1024];
        glGetShaderInfoLog(s, sizeof(log), nullptr, log);
        throw std::runtime_error(std::string("GLSL compile failed: ") + log);
    }
    return s;
}

static Prog makeProg(const char *vs, const char *fs) {
    Prog p;
    p.id = glCreateProgram();
    glAttachShader(p.id, compile(GL_VERTEX_SHADER, vs));
    glAttachShader(p.id, compile(GL_FRAGMENT_SHADER, fs));
    glLinkProgram(p.id);
    GLint ok = 0;
    glGetProgramiv(p.id, GL_LINK_STATUS, &ok);
    if (!ok) {
        char log[1024];
        glGetProgramInfoLog(p.id, sizeof(log), nullptr, log);
        throw std::runtime_error(std::string("GL link failed: ") + log);
    }
    p.base = glGetUniformLocation(p.id, "u_base");
    p.layer = glGetUniformLocation(p.id, "u_layer");
    p.time = glGetUniformLocation(p.id, "u_time");
    return p;
}

static void setU(const Prog &p, int base, float layer, float time) {
    glUniform1i(p.base, base);
    glUniform1f(p.layer, layer);
    glUniform1f(p.time, time);
}

std::string runGles(int frames) {
    EGLDisplay dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (dpy == EGL_NO_DISPLAY || !eglInitialize(dpy, nullptr, nullptr))
        throw std::runtime_error("eglInitialize failed");
    const EGLint ca[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
                         EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
    EGLConfig cfg;
    EGLint n = 0;
    if (!eglChooseConfig(dpy, ca, &cfg, 1, &n) || n < 1) throw std::runtime_error("no ES3 EGL config");
    const EGLint pa[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
    EGLSurface surf = eglCreatePbufferSurface(dpy, cfg, pa);
    const EGLint xa[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    EGLContext ctx = eglCreateContext(dpy, cfg, EGL_NO_CONTEXT, xa);
    if (surf == EGL_NO_SURFACE || ctx == EGL_NO_CONTEXT) throw std::runtime_error("EGL context creation failed");
    if (!eglMakeCurrent(dpy, surf, surf, ctx)) throw std::runtime_error("eglMakeCurrent failed");

    std::string renderer = (const char *)glGetString(GL_RENDERER);
    std::string version = (const char *)glGetString(GL_VERSION);
    std::string vendor = (const char *)glGetString(GL_VENDOR);
    LOGI("GLES: %s | %s | %s", vendor.c_str(), renderer.c_str(), version.c_str());

    // Render target.
    GLuint colorTex, fbo;
    glGenTextures(1, &colorTex);
    glBindTexture(GL_TEXTURE_2D, colorTex);
    glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, W, H);
    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, colorTex, 0);
    if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE)
        throw std::runtime_error("framebuffer incomplete");

    // Sampled texture (same procedural pattern as the Vulkan side).
    GLuint tex;
    glGenTextures(1, &tex);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, TEX_SIZE, TEX_SIZE);
    std::vector<unsigned char> px((size_t)TEX_SIZE * TEX_SIZE * 4);
    for (int y = 0; y < TEX_SIZE; y++)
        for (int x = 0; x < TEX_SIZE; x++) {
            unsigned char *p = &px[((size_t)y * TEX_SIZE + x) * 4];
            p[0] = (unsigned char)(x ^ y);
            p[1] = (unsigned char)(x * 3 + y);
            p[2] = (unsigned char)(y * 5 - x);
            p[3] = 255;
        }
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, TEX_SIZE, TEX_SIZE, GL_RGBA, GL_UNSIGNED_BYTE, px.data());
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);

    Prog pFill = makeProg(QUAD_VS, FILL_FS);
    Prog pAlu = makeProg(QUAD_VS, ALU_FS);
    Prog pTex = makeProg(QUAD_VS, TEX_FS);
    Prog pInst = makeProg(INST_VS, INST_FS);
    glUseProgram(pTex.id);
    glUniform1i(glGetUniformLocation(pTex.id, "tex"), 0);

    Prog pScene = makeProg(SCENE_VS, SCENE_FS);
    GLint sceneVp = glGetUniformLocation(pScene.id, "u_vp");
    GLuint depthRb, sceneFbo;
    glGenRenderbuffers(1, &depthRb);
    glBindRenderbuffer(GL_RENDERBUFFER, depthRb);
    glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT16, W, H);
    glGenFramebuffers(1, &sceneFbo);
    glBindFramebuffer(GL_FRAMEBUFFER, sceneFbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, colorTex, 0);
    glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, depthRb);
    if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE)
        throw std::runtime_error("scene framebuffer incomplete");

    char headBuf[1024];
    snprintf(headBuf, sizeof(headBuf), "{\"backend\":\"gles\",\"device\":\"%s\",\"api\":\"%s\",\"vendor\":\"%s\",\"tests\":[",
             jsonEscape(renderer).c_str(), jsonEscape(version).c_str(), jsonEscape(vendor).c_str());
    const std::string head = headBuf;

    auto drawScene = [&](float t) {
        glBindFramebuffer(GL_FRAMEBUFFER, sceneFbo);
        glViewport(0, 0, W, H);
        glClearColor(0.53f, 0.81f, 0.92f, 1.0f);
        glClearDepthf(1.0f);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LESS);
        glDisable(GL_BLEND);
        glUseProgram(pScene.id);
        Mat4 vp = sceneVP(t);
        glUniformMatrix4fv(sceneVp, 1, GL_FALSE, vp.m);
        for (int c = 0; c < SCENE_CUBES; c++) glDrawArrays(GL_TRIANGLES, c * CUBE_VERTS, CUBE_VERTS);
        glDisable(GL_DEPTH_TEST);
    };

    std::string tests;
    for (int k = 0; k < T_COUNT; k++) {
        const TestDef &t = TESTS[k];
        int nf = std::max(10, frames / t.divisor);
        auto submit = [&](int i) {
            float time = (float)i * 0.01f;
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glViewport(0, 0, W, H);
            glClearColor(0.1f, 0.1f, 0.15f, 1.0f);
            glClear(GL_COLOR_BUFFER_BIT);
            if (k == T_FILL) {
                glEnable(GL_BLEND);
                glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
            } else {
                glDisable(GL_BLEND);
            }
            switch (k) {
            case T_FILL:
                glUseProgram(pFill.id);
                for (int l = 0; l < FILL_LAYERS; l++) { setU(pFill, 0, (float)l, time); glDrawArrays(GL_TRIANGLES, 0, 6); }
                break;
            case T_ALU:
                glUseProgram(pAlu.id);
                for (int l = 0; l < ALU_LAYERS; l++) { setU(pAlu, 0, (float)l, time); glDrawArrays(GL_TRIANGLES, 0, 6); }
                break;
            case T_TEX:
                glUseProgram(pTex.id);
                glActiveTexture(GL_TEXTURE0);
                glBindTexture(GL_TEXTURE_2D, tex);
                for (int l = 0; l < TEX_LAYERS; l++) { setU(pTex, 0, (float)l, time); glDrawArrays(GL_TRIANGLES, 0, 6); }
                break;
            case T_GEOM:
                glUseProgram(pInst.id);
                setU(pInst, 0, 0.0f, time);
                glDrawArraysInstanced(GL_TRIANGLES, 0, 6, GEOM_INSTANCES);
                break;
            case T_DRAWS:
                glUseProgram(pInst.id);
                for (int d = 0; d < DRAW_CALLS; d++) { setU(pInst, d * 7, 0.0f, time); glDrawArrays(GL_TRIANGLES, 0, 6); }
                break;
            }
            glFlush();
        };
        auto wait = [&]() { glFinish(); };
        savePartial(head, tests, t.id);
        if (!tests.empty()) tests += ",";
        tests += measureTest(t, nf, submit, wait);
    }

    // 3D scene (plain draws; OpenGL ES 3.0 has no multi-draw-indirect).
    {
        const TestDef &t = SCENE_TESTS[S_PLAIN];
        int nf = std::max(10, frames / t.divisor);
        savePartial(head, tests, t.id);
        auto submit = [&](int i) { drawScene((float)i * 0.02f); glFlush(); };
        auto wait = [&]() { glFinish(); };
        tests += ",";
        tests += measureTest(t, nf, submit, wait);

        // Capture one frame at a fixed camera for the preview and the cross-API comparison.
        drawScene(0.5f);
        glFinish();
        std::vector<uint8_t> raw((size_t)W * H * 4), flipped((size_t)W * H * 4);
        glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, raw.data());
        for (int y = 0; y < H; y++)
            memcpy(&flipped[(size_t)y * W * 4], &raw[(size_t)(H - 1 - y) * W * 4], (size_t)W * 4);
        if (!g_outDir.empty()) writeFileBytes(g_outDir + "/frame_gles.rgba", flipped.data(), flipped.size());
    }

    eglMakeCurrent(dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    return head + tests + "]}";
}
