package com.dshlite.preview

import java.io.File

/**
 * Bounded, line-safe appending for the small diagnostic logs. When a file
 * would exceed its cap, it is replaced by a tail that starts on a complete
 * line, keeping roughly half the cap so rotation is amortized.
 */
object LogFiles {
    const val MAX_DSH_LOG = 4L * 1024 * 1024
    const val MAX_CONTROL_LOG = 2L * 1024 * 1024
    const val MAX_A11Y_LOG = 2L * 1024 * 1024
    const val MAX_EXTRACT_LOG = 1L * 1024 * 1024

    private val lock = Any()

    fun append(file: File, text: String, maxBytes: Long) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        synchronized(lock) {
            file.parentFile?.mkdirs()
            if (file.length() > 0 && file.length() + bytes.size > maxBytes) {
                rotate(file, maxBytes, bytes.size)
            }
            file.appendBytes(bytes)
        }
    }

    private fun rotate(file: File, maxBytes: Long, incoming: Int) {
        val all = file.readBytes()
        val limit = maxOf(0L, maxBytes - incoming)
        val keep = minOf(limit, maxBytes / 2)
        if (keep <= 0) {
            file.writeBytes(ByteArray(0))
            return
        }
        val start = (all.size - keep).coerceAtLeast(0).toInt()
        var lineStart = start
        if (start > 0) {
            var newline = start
            while (newline < all.size && all[newline] != '\n'.code.toByte()) newline++
            lineStart = if (newline < all.size) newline + 1 else all.size
        }
        file.writeBytes(all.copyOfRange(lineStart, all.size))
    }
}
