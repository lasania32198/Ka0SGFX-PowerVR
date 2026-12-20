#pragma once
#include <algorithm>
#include <chrono>
#include <cstdio>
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
inline std::string measureTest(const TestDef &t, int frames, Submit submit, Wait wait) {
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
    char buf[512];
    snprintf(buf, sizeof(buf),
             "{\"id\":\"%s\",\"label\":\"%s\",\"frames\":%d,\"avg\":%.3f,\"p50\":%.3f,\"p95\":%.3f,"
             "\"min\":%.3f,\"max\":%.3f,\"cpu\":%.3f}",
             t.id, t.label, frames, a.avg, a.p50, a.p95, a.mn, a.mx, c.avg);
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

std::string runGles(int frames);
std::string runVulkan(bool custom, const std::string &hookDir, const std::string &driverDir,
                      const std::string &driverName, int frames);
