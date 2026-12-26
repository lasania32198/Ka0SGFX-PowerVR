#pragma once
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <stdexcept>
#include <string>
#include <vector>
#include <android/log.h>

#define LOG_TAG "PvrBench"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

constexpr int W = 1280;
constexpr int H = 720;
constexpr int TEX_SIZE = 512;
constexpr int WARMUP = 20;

enum TestKind { T_FILL = 0, T_ALU, T_TEX, T_GEOM, T_DRAWS, T_COUNT };

struct TestDef {
    const char *id;
    const char *label;
    int divisor; // frames = requested / divisor (heavy tests run fewer frames)
};

inline const TestDef TESTS[T_COUNT] = {
    {"fill", "Fill rate: 24 blended full-screen layers", 1},
    {"alu", "Shader ALU: 4 layers x 48 sin/cos steps", 1},
    {"tex", "Texture: 8 layers of 512px bilinear", 1},
    {"geom", "Geometry: 20000 instanced quads, 1 draw", 1},
    {"draws", "Draw calls: 3000 draws per frame", 2},
};

constexpr int FILL_LAYERS = 24;
constexpr int ALU_LAYERS = 4;
constexpr int TEX_LAYERS = 8;
constexpr int GEOM_INSTANCES = 20000;
constexpr int DRAW_CALLS = 3000;


// ---- 3D scene: a heightfield of 48x48 unit cubes, one draw (36 vertices) per cube.
constexpr int SCENE_GRID = 48;
constexpr int SCENE_CUBES = SCENE_GRID * SCENE_GRID;
constexpr int CUBE_VERTS = 36;

enum SceneKind { S_PLAIN = 0, S_IND1, S_MDI, S_MDI_FI, S_COUNT };
inline const TestDef SCENE_TESTS[S_COUNT] = {
    {"scene", "3D scene: 2304 plain draws", 4},
    {"scene_ind1", "3D scene: 2304 single indirect draws", 4},
    {"scene_mdi", "3D scene: 1 multi-draw-indirect (firstVertex)", 4},
    {"scene_mdi_fi", "3D scene: 1 multi-draw-indirect (firstInstance)", 4},
};

struct Mat4 { float m[16]; };  // column-major, element (row r, col c) = m[c * 4 + r]

inline Mat4 mat4Mul(const Mat4 &a, const Mat4 &b) {
    Mat4 r;
    for (int c = 0; c < 4; c++)
        for (int row = 0; row < 4; row++) {
            float s = 0;
            for (int k = 0; k < 4; k++) s += a.m[k * 4 + row] * b.m[c * 4 + k];
            r.m[c * 4 + row] = s;
        }
    return r;
}

inline Mat4 mat4Perspective(float fovy, float aspect, float n, float f) {
    Mat4 r{};
    float t = 1.0f / std::tan(fovy * 0.5f);
    r.m[0] = t / aspect;
    r.m[5] = t;
    r.m[10] = (f + n) / (n - f);
    r.m[11] = -1.0f;
    r.m[14] = 2.0f * f * n / (n - f);
    return r;
}

inline Mat4 mat4LookAt(const float e[3], const float c[3]) {
    float z[3] = {e[0] - c[0], e[1] - c[1], e[2] - c[2]};
    float zl = std::sqrt(z[0] * z[0] + z[1] * z[1] + z[2] * z[2]);
    for (float &v : z) v /= zl;
    // up = (0,1,0): x = up x z
    float x[3] = {z[2], 0.0f, -z[0]};
    float xl = std::sqrt(x[0] * x[0] + x[2] * x[2]);
    for (float &v : x) v /= xl;
    float y[3] = {z[1] * x[2] - z[2] * x[1], z[2] * x[0] - z[0] * x[2], z[0] * x[1] - z[1] * x[0]};
    Mat4 r{};
    r.m[0] = x[0]; r.m[1] = y[0]; r.m[2] = z[0];
    r.m[4] = x[1]; r.m[5] = y[1]; r.m[6] = z[1];
    r.m[8] = x[2]; r.m[9] = y[2]; r.m[10] = z[2];
    r.m[12] = -(x[0] * e[0] + x[1] * e[1] + x[2] * e[2]);
    r.m[13] = -(y[0] * e[0] + y[1] * e[1] + y[2] * e[2]);
    r.m[14] = -(z[0] * e[0] + z[1] * e[1] + z[2] * e[2]);
    r.m[15] = 1.0f;
    return r;
}

// OpenGL-convention view-projection of the orbiting camera at time t.
inline Mat4 sceneVP(float t) {
    float eye[3] = {24.0f + 45.0f * std::cos(t), 30.0f, 24.0f + 45.0f * std::sin(t)};
    float ctr[3] = {24.0f, 3.0f, 24.0f};
    return mat4Mul(mat4Perspective(1.0f, (float)W / (float)H, 2.0f, 200.0f), mat4LookAt(eye, ctr));
}

// Percentage of pixels where any channel differs by more than `thr` (RGBA8 buffers of equal size).
inline double diffPercent(const std::vector<uint8_t> &a, const std::vector<uint8_t> &b, int thr = 8) {
    if (a.size() != b.size() || a.empty()) return 100.0;
    size_t px = a.size() / 4, n = 0;
    for (size_t i = 0; i < px; i++) {
        const uint8_t *p = &a[i * 4], *q = &b[i * 4];
        if (std::abs((int)p[0] - q[0]) > thr || std::abs((int)p[1] - q[1]) > thr || std::abs((int)p[2] - q[2]) > thr) n++;
    }
    return 100.0 * (double)n / (double)px;
}

inline std::string g_outDir;

inline void writeFileBytes(const std::string &path, const void *data, size_t len) {
    std::ofstream o(path, std::ios::binary | std::ios::trunc);
    o.write((const char *)data, (std::streamsize)len);
}

// Written before each test starts: if the process dies mid-test, the app still has everything so far.
inline void savePartial(const std::string &head, const std::string &tests, const char *nextId) {
    if (g_outDir.empty()) return;
    std::string j = head + tests + "],\"crashedIn\":\"" + nextId + "\"}";
    writeFileBytes(g_outDir + "/partial.json", j.data(), j.size());
}

inline double nowMs() {
    using namespace std::chrono;
    return duration<double, std::milli>(steady_clock::now().time_since_epoch()).count();
}

struct Stat {
    double avg = 0, p50 = 0, p95 = 0, mn = 0, mx = 0;
};

inline Stat computeStat(std::vector<double> v) {
    Stat s;
    if (v.empty()) return s;
    std::sort(v.begin(), v.end());
    double sum = 0;
    for (double d : v) sum += d;
    s.avg = sum / v.size();
    s.p50 = v[v.size() / 2];
    s.p95 = v[std::min(v.size() - 1, (size_t)(v.size() * 0.95))];
    s.mn = v.front();
    s.mx = v.back();
    return s;
}

// Runs `warm` untimed frames, then `frames` timed ones.
// submit(i): records and submits the frame. wait(): blocks until the GPU finished it.
// cpu = time inside submit(), total = submit + wait.
template <class Submit, class Wait>
inline std::string measureTest(const TestDef &t, int frames, Submit submit, Wait wait,
                               const std::string &extra = "") {
    std::vector<double> cpu, total;
    cpu.reserve(frames);
    total.reserve(frames);
    for (int i = 0; i < WARMUP + frames; i++) {
        double t0 = nowMs();
        submit(i);
        double t1 = nowMs();
        wait();
        double t2 = nowMs();
        if (i >= WARMUP) {
            cpu.push_back(t1 - t0);
            total.push_back(t2 - t0);
        }
    }
    Stat c = computeStat(cpu), a = computeStat(total);
    char buf[768];
    snprintf(buf, sizeof(buf),
             "{\"id\":\"%s\",\"label\":\"%s\",\"frames\":%d,\"avg\":%.3f,\"p50\":%.3f,\"p95\":%.3f,"
             "\"min\":%.3f,\"max\":%.3f,\"cpu\":%.3f%s}",
             t.id, t.label, frames, a.avg, a.p50, a.p95, a.mn, a.mx, c.avg, extra.c_str());
    LOGI("%s: avg %.3f ms p95 %.3f ms cpu %.3f ms", t.id, a.avg, a.p95, c.avg);
    return buf;
}

inline std::string jsonEscape(const std::string &s) {
    std::string o;
    for (char c : s) {
        if (c == '"' || c == '\\') { o.push_back('\\'); o.push_back(c); }
        else if (c == '\n') o += "\\n";
        else if ((unsigned char)c < 0x20) o.push_back(' ');
        else o.push_back(c);
    }
    return o;
}

inline std::string skippedTest(const TestDef &t, const char *why) {
    char buf[512];
    snprintf(buf, sizeof(buf), "{\"id\":\"%s\",\"label\":\"%s\",\"skipped\":\"%s\"}", t.id, t.label, why);
    return buf;
}

std::string runGles(int frames);
std::string runVulkan(bool custom, const std::string &hookDir, const std::string &driverDir,
                      const std::string &driverName, int frames);
