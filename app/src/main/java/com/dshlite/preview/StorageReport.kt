package com.dshlite.preview

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale

/**
 * Read-only storage accounting for app-private directories.
 *
 * Never follows symlinks, never deletes or truncates anything, and never scans
 * shared/external storage. Callers run [scan] off the main thread.
 *
 * Project folders are part of the workspace, so the workspace figure includes
 * them; the projects figure is reported separately as a sub-item. The old
 * shared PRoot store (userdata/l2s) is reported only if it still exists; the
 * co-located .l2s entries of 0.13.1 are counted inside their containing
 * directory, not analyzed or cleaned here.
 */
object StorageReport {
    data class Report(
        val rootfs: Long,
        val runtimeLeftovers: Long,
        val leftoverNames: List<String>,
        val dsh: Long,
        val workspace: Long,
        val projects: Long,
        val legacyL2s: Long,
        val legacyL2sPresent: Boolean,
        val logs: Long,
        val cache: Long,
        val webView: Long,
        val webViewPresent: Boolean,
        val unreadable: Int,
        val symlinksSkipped: Int,
    )

    private class Totals {
        var bytes: Long = 0
        var unreadable: Int = 0
        var symlinks: Int = 0
    }

    fun scan(filesDir: File, cacheDir: File, webViewDir: File?): Report {
        val global = Totals()

        fun sizeOf(file: File?): Long {
            if (file == null) return 0
            val local = Totals()
            measure(file, local)
            global.unreadable += local.unreadable
            global.symlinks += local.symlinks
            return local.bytes
        }

        val runtimeDir = File(filesDir, "runtime")
        val rootfs = File(runtimeDir, "rootfs")
        val leftovers = runtimeDir.listFiles()
            ?.filter { it.name.startsWith("rootfs.") }
            ?.sortedBy { it.name }
            ?: emptyList()

        val userData = File(filesDir, "userdata")
        val dsh = File(userData, "dsh")
        val workspace = File(userData, "workspace")
        val projects = File(workspace, "projects")
        val legacy = File(userData, "l2s")
        val legacyPresent = Files.exists(legacy.toPath(), LinkOption.NOFOLLOW_LINKS)
        val logs = File(filesDir, "logs")
        val webViewPresent = webViewDir != null &&
            Files.exists(webViewDir.toPath(), LinkOption.NOFOLLOW_LINKS)

        return Report(
            rootfs = sizeOf(rootfs),
            runtimeLeftovers = leftovers.sumOf { sizeOf(it) },
            leftoverNames = leftovers.map { it.name },
            dsh = sizeOf(dsh),
            workspace = sizeOf(workspace),
            projects = sizeOf(projects),
            legacyL2s = if (legacyPresent) sizeOf(legacy) else 0,
            legacyL2sPresent = legacyPresent,
            logs = sizeOf(logs),
            cache = sizeOf(cacheDir),
            webView = if (webViewPresent) sizeOf(webViewDir) else 0,
            webViewPresent = webViewPresent,
            unreadable = global.unreadable,
            symlinksSkipped = global.symlinks,
        )
    }

    /**
     * Sum regular files under [root] without following symlinks. Unreadable
     * entries are counted and skipped; they never fail the whole scan.
     */
    private fun measure(root: File, totals: Totals) {
        val path = root.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return
        if (Files.isSymbolicLink(path)) {
            totals.symlinks++
            return
        }
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                try {
                    totals.bytes += Files.size(path)
                } catch (_: IOException) {
                    totals.unreadable++
                }
            }
            return
        }
        try {
            Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isSymbolicLink) {
                        totals.symlinks++
                    } else if (attrs.isRegularFile) {
                        totals.bytes += attrs.size()
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                    totals.unreadable++
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (exc != null) totals.unreadable++
                    return FileVisitResult.CONTINUE
                }
            })
        } catch (_: IOException) {
            totals.unreadable++
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var index = -1
        while (value >= 1024.0 && index < units.size - 1) {
            value /= 1024.0
            index++
        }
        return if (value >= 100) {
            String.format(Locale.US, "%.0f %s", value, units[index])
        } else {
            String.format(Locale.US, "%.1f %s", value, units[index])
        }
    }
}
