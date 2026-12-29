package com.dshlite.preview

import android.content.Context
import android.net.Uri
import java.io.File

/** Small helpers for user-selected documents (SAF), all without storage permissions. */
object SafFiles {
    fun copyToTemp(context: Context, uri: Uri, prefix: String): File {
        val out = File.createTempFile(prefix, ".tmp", context.cacheDir)
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("无法打开所选文件")
            input.use { source ->
                out.outputStream().use { dest ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = source.read(buf)
                        if (n < 0) break
                        dest.write(buf, 0, n)
                    }
                }
            }
            return out
        } catch (e: Throwable) {
            runCatching { out.delete() }
            throw e
        }
    }

    fun writeText(context: Context, uri: Uri, text: String) {
        val output = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IllegalStateException("无法写入所选文件")
        output.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }
}
