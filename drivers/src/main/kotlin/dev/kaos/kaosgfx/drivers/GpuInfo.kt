package dev.kaos.kaosgfx.drivers

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import kotlinx.serialization.Serializable

@Serializable
enum class GpuGen(val label: String) {
    ROGUE("PowerVR Rogue"),
    UNKNOWN("Unknown")
}

@Serializable
data class PowerVrGpu(
    val model: Int?,
    val gen: GpuGen,
    val rawRenderer: String,
    val socModel: String = "",
    val pageSizeKb: Int = 4
) {
    val displayName: String
        get() = when {
            gen == GpuGen.ROGUE && model != null -> "PowerVR Rogue GE$model"
            gen == GpuGen.ROGUE -> rawRenderer.ifBlank { "PowerVR Rogue" }
            rawRenderer.isNotBlank() -> rawRenderer
            else -> "Unknown GPU"
        }
}

object GpuDetector {

    private val GE_REGEX = Regex("""(?i)\bGE(\d{4})\b""")

    // SoC prefix -> PowerVR model, used when the GL renderer string is unavailable.
    private val SOC_FALLBACK_MAP = mapOf(
        "SC9863" to 8322   // Unisoc SC9863A: PowerVR Rogue GE8322
    )

    @Volatile
    private var cachedGpu: PowerVrGpu? = null

    fun detect(): PowerVrGpu {
        cachedGpu?.let { return it }

        val soc = getSocModel()
        val pageSizeKb = detectPageSizeKb()

        // 1. GL_RENDERER from a 1x1 Pbuffer EGL context ("PowerVR Rogue GE8322")
        val eglRaw = queryGlRenderer()
        if (!eglRaw.isNullOrBlank()) {
            val parsed = parseGpuString(eglRaw, soc, pageSizeKb)
            if (parsed.gen != GpuGen.UNKNOWN) {
                cachedGpu = parsed
                return parsed
            }
        }

        // 2. SoC lookup table
        val normalizedSoc = soc.uppercase().trim()
        val fallbackModel = SOC_FALLBACK_MAP.entries.firstOrNull { normalizedSoc.contains(it.key) }?.value
        val result = if (fallbackModel != null) {
            PowerVrGpu(
                model = fallbackModel,
                gen = GpuGen.ROGUE,
                rawRenderer = eglRaw ?: "PowerVR Rogue GE$fallbackModel ($soc)",
                socModel = soc,
                pageSizeKb = pageSizeKb
            )
        } else {
            PowerVrGpu(
                model = null,
                gen = GpuGen.UNKNOWN,
                rawRenderer = eglRaw ?: "Unknown GPU (${soc.ifBlank { "Unknown SoC" }})",
                socModel = soc,
                pageSizeKb = pageSizeKb
            )
        }
        cachedGpu = result
        return result
    }

    fun parseGpuString(raw: String, socModel: String = "", pageSizeKb: Int = 4): PowerVrGpu {
        val isPowerVr = raw.contains("powervr", ignoreCase = true)
        val model = GE_REGEX.find(raw)?.groupValues?.get(1)?.toIntOrNull()
        return PowerVrGpu(
            model = model,
            gen = if (isPowerVr) GpuGen.ROGUE else GpuGen.UNKNOWN,
            rawRenderer = raw.trim(),
            socModel = socModel,
            pageSizeKb = pageSizeKb
        )
    }

    private fun queryGlRenderer(): String? {
        var display = EGL14.EGL_NO_DISPLAY
        var surface = EGL14.EGL_NO_SURFACE
        var context = EGL14.EGL_NO_CONTEXT
        return try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return null
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null

            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] == 0) {
                return null
            }
            val cfg = configs[0] ?: return null

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, cfg, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            if (context == EGL14.EGL_NO_CONTEXT) return null

            val pbufAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            surface = EGL14.eglCreatePbufferSurface(display, cfg, pbufAttribs, 0)
            if (surface == EGL14.EGL_NO_SURFACE) return null

            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return null
            GLES20.glGetString(GLES20.GL_RENDERER)
        } catch (_: Throwable) {
            null
        } finally {
            try {
                if (display != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                    if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                    EGL14.eglTerminate(display)
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun getSocModel(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val soc = Build.SOC_MODEL
            if (!soc.isNullOrBlank() && soc != Build.UNKNOWN) return soc
        }
        return try {
            val proc = ProcessBuilder("getprop", "ro.soc.model").start()
            proc.inputStream.bufferedReader().readText().trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun detectPageSizeKb(): Int {
        return try {
            val pageSize = android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE)
            if (pageSize > 0) (pageSize / 1024).toInt() else 4
        } catch (_: Throwable) {
            4
        }
    }
}
