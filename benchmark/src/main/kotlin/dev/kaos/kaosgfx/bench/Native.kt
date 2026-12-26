package dev.kaos.kaosgfx.bench

/** JNI entry point. backend: 0 = OpenGL ES, 1 = Vulkan (custom driver), 2 = Vulkan (system driver). */
object Native {
    init {
        System.loadLibrary("kaosbench")
    }

    @JvmStatic
    external fun run(backend: Int, hookDir: String, driverDir: String, driverName: String, frames: Int, outDir: String): String
}

object Proto {
    const val MSG_RUN = 1
    const val MSG_RESULT = 2
}
