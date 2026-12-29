package com.dshlite.preview

import android.content.Context
import android.system.Os
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

/**
 * Persistent user data lives outside the runtime rootfs:
 *
 *   files/userdata/dsh       -> bound to /root/.dsh (DSH_HOME: config, keys, sessions)
 *   files/userdata/workspace -> bound to /root/workspace
 *
 * Re-extracting or upgrading files/runtime never touches these directories.
 * Older versions kept the data inside files/runtime/rootfs/root; on the first
 * launch after upgrading, that data is moved out before any runtime switch.
 */
object UserData {
    fun rootDir(context: Context): File = File(context.filesDir, "userdata")
    fun dshDir(context: Context): File = File(rootDir(context), "dsh")
    fun workspaceDir(context: Context): File = File(rootDir(context), "workspace")

    /**
     * Idempotent: create the userdata directories, migrate legacy data that is
     * still inside the runtime rootfs, and make sure the bind targets exist.
     * Throws if legacy data is present but cannot be migrated, so callers can
     * abort a runtime switch instead of losing user data.
     */
    @Synchronized
    fun ensureMigrated(context: Context) {
        val root = rootDir(context)
        val dsh = dshDir(context)
        val workspace = workspaceDir(context)
        // A data restore uses root -> old, staging -> root. Recover a crash
        // between those two renames before creating empty directories.
        DataBackup.recoverInterrupted(root)
        if (!root.isDirectory && !root.mkdirs()) throw IllegalStateException("无法创建用户数据目录")
        if (!dsh.isDirectory && !dsh.mkdirs()) throw IllegalStateException("无法创建用户数据目录")
        if (!workspace.isDirectory && !workspace.mkdirs()) throw IllegalStateException("无法创建用户数据目录")

        val rootfs = RuntimeInstaller.rootfsDir(context)
        migrateIfNeeded(File(rootfs, "root/.dsh"), dsh)
        migrateIfNeeded(File(rootfs, "root/workspace"), workspace)

        // The bind mount targets must exist inside the rootfs. The archive ships
        // empty placeholders; recreate them defensively if they went missing.
        File(rootfs, "root/.dsh").mkdirs()
        File(rootfs, "root/workspace").mkdirs()
        runCatching { Os.chmod(dsh.absolutePath, 0x1C0) }        // 0700
        runCatching { Os.chmod(workspace.absolutePath, 0x1ED) }  // 0755
    }

    private fun migrateIfNeeded(legacy: File, target: File) {
        if (!legacy.isDirectory) return
        if (legacy.list().isNullOrEmpty()) return
        // Already separated (or a previous migration left data here): the
        // userdata copy is authoritative, never overwrite it with the old one.
        if (!target.list().isNullOrEmpty()) return

        if (target.exists() && !target.deleteRecursively()) {
            throw IllegalStateException("无法准备用户数据目录：${target.absolutePath}")
        }
        if (legacy.renameTo(target)) return

        // Same-volume rename failed (unexpected): copy to a sibling temp dir,
        // swap it in, then remove the legacy copy only after success.
        val staging = File(target.parentFile, target.name + ".migrating")
        if (staging.exists()) staging.deleteRecursively()
        try {
            copyTree(legacy, staging)
            if (!staging.renameTo(target)) {
                throw IllegalStateException("无法切换到新的用户数据目录")
            }
            legacy.deleteRecursively()
        } catch (e: Exception) {
            runCatching { staging.deleteRecursively() }
            throw IllegalStateException("迁移旧用户数据失败（${legacy.name}）：${e.message}", e)
        }
    }

    private fun copyTree(src: File, dst: File) {
        val srcPath = src.toPath()
        if (Files.isSymbolicLink(srcPath)) {
            dst.parentFile?.mkdirs()
            Files.createSymbolicLink(dst.toPath(), Files.readSymbolicLink(srcPath))
        } else if (src.isDirectory) {
            if (!dst.isDirectory && !dst.mkdirs()) throw IllegalStateException("无法创建目录：$dst")
            src.listFiles()?.forEach { child ->
                copyTree(child, File(dst, child.name))
            }
        } else if (src.isFile) {
            dst.parentFile?.mkdirs()
            src.inputStream().use { input ->
                dst.outputStream().use { output -> input.copyTo(output) }
            }
            runCatching { dst.setLastModified(src.lastModified()) }
        }
    }
}
