package dev.kaos.kaosgfx.domain

import android.os.StatFs
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.abs

/**
 * Storage helpers tuned for big APKs on slow eMMC: kernel-side copies (no 8 KB user-space buffer),
 * atomic writes so a killed copy never leaves a truncated "backup", and cheap up-to-date checks
 * so an unchanged multi-hundred-MB APK is not rewritten on every patch.
 */
object FileCopy {

    /** True when [dst] already is a finished copy of [src] (same size and modification time). */
    fun isUpToDate(src: File, dst: File): Boolean =
        dst.isFile &&
            dst.length() == src.length() &&
            abs(dst.lastModified() - src.lastModified()) < 2000L

    /** Copies [src] to [dst] unless it is already up to date. Returns true when bytes were written. */
    fun copyIfChanged(src: File, dst: File): Boolean {
        if (isUpToDate(src, dst)) return false
        copyAtomic(src, dst)
        return true
    }

    /** Copies to "<dst>.part" first and renames on success, so [dst] is never half-written. */
    fun copyAtomic(src: File, dst: File) {
        dst.parentFile?.mkdirs()
        val part = File(dst.parentFile, dst.name + ".part")
        try {
            transfer(src, part)
            if (dst.exists()) dst.delete()
            if (!part.renameTo(dst)) {
                transfer(part, dst)
                part.delete()
            }
            dst.setLastModified(src.lastModified())
        } finally {
            if (part.exists()) part.delete()
        }
    }

    private fun transfer(src: File, dst: File) {
        FileInputStream(src).channel.use { input ->
            FileOutputStream(dst).channel.use { output ->
                val size = input.size()
                var pos = 0L
                while (pos < size) {
                    val n = input.transferTo(pos, size - pos, output)
                    if (n <= 0L) break
                    pos += n
                }
                if (pos < size) {
                    // Some filesystems (FUSE) can refuse transferTo: finish with a plain 1 MiB buffer.
                    input.position(pos)
                    output.position(pos)
                    val buf = java.nio.ByteBuffer.allocateDirect(1 shl 20)
                    while (true) {
                        buf.clear()
                        if (input.read(buf) <= 0) break
                        buf.flip()
                        while (buf.hasRemaining()) output.write(buf)
                    }
                }
            }
        }
    }

    /** Free bytes on the volume holding [dir] (walks up to the nearest existing parent). */
    fun freeBytes(dir: File): Long {
        var d: File? = dir
        while (d != null && !d.exists()) d = d.parentFile
        return try {
            StatFs((d ?: dir).absolutePath).availableBytes
        } catch (_: Exception) {
            Long.MAX_VALUE
        }
    }

    fun mb(bytes: Long): Long = bytes / (1024 * 1024)
}
