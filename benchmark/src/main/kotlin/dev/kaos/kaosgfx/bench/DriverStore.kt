package dev.kaos.kaosgfx.bench

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream

class DriverEntry(val label: String, val asset: String)

/** Unpacks a driver zip bundled in assets/drivers into private storage (dlopen needs a private path). */
object DriverStore {

    private val known = listOf(
        DriverEntry("v5.1 + float32 filtering", "PowerVR-GE8322-patched-v5.1-f32.zip"),
        DriverEntry("v5 (stable)", "PowerVR-GE8322-patched-v5.zip")
    )

    fun available(ctx: Context): List<DriverEntry> {
        val present = ctx.assets.list("drivers")?.toSet() ?: emptySet()
        return known.filter { it.asset in present }
    }

    /** Returns (directory, library file name). */
    fun install(ctx: Context, d: DriverEntry): Pair<String, String> {
        val dir = File(ctx.filesDir, "drivers/" + d.asset.removeSuffix(".zip"))
        dir.mkdirs()
        ctx.assets.open("drivers/" + d.asset).use { input ->
            ZipInputStream(input).use { zip ->
                var e = zip.nextEntry
                while (e != null) {
                    if (!e.isDirectory) {
                        val target = File(dir, File(e.name).name)
                        target.outputStream().use { zip.copyTo(it) }
                        target.setReadable(true, false)
                    }
                    e = zip.nextEntry
                }
            }
        }
        dir.setExecutable(true, false)
        dir.setReadable(true, false)
        var lib = "libvulkan_ge8322.so"
        val meta = File(dir, "meta.json")
        if (meta.exists()) {
            lib = try {
                JSONObject(meta.readText()).optString("libraryName", lib)
            } catch (_: Exception) {
                lib
            }
        }
        if (!File(dir, lib).exists()) throw IllegalStateException("driver library $lib missing in ${d.asset}")
        return Pair(dir.absolutePath, lib)
    }
}
