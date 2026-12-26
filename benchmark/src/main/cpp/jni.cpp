#include "common.h"
#include <jni.h>

static std::string str(JNIEnv *env, jstring s) {
    if (!s) return "";
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string r(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return r;
}

// backend: 0 = OpenGL ES, 1 = Vulkan (custom driver via libadrenotools), 2 = Vulkan (system driver)
extern "C" JNIEXPORT jstring JNICALL Java_dev_kaos_kaosgfx_bench_Native_run(
    JNIEnv *env, jclass, jint backend, jstring hookDir, jstring driverDir, jstring driverName, jint frames, jstring outDir) {
    std::string out;
    g_outDir = str(env, outDir);
    try {
        if (backend == 0) out = runGles(frames);
        else out = runVulkan(backend == 1, str(env, hookDir), str(env, driverDir), str(env, driverName), frames);
    } catch (const std::exception &e) {
        LOGE("benchmark failed: %s", e.what());
        out = std::string("{\"error\":\"") + jsonEscape(e.what()) + "\"}";
    }
    return env->NewStringUTF(out.c_str());
}
