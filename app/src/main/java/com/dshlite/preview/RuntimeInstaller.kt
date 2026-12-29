package com.dshlite.preview

import android.content.Context
import android.os.Build
import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.json.JSONObject
import org.tukaani.xz.XZInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Extracts the bundled Ubuntu/Node/DSH rootfs into app-private storage.
 * The archive contains only directories, regular files and symlinks.
 */
object RuntimeInstaller {
    private fun log(context: Context, message: String) {
        runCatching {
            val dir = File(context.filesDir, "logs").apply { mkdirs() }
            val line = "[${SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())}] $message\n"
            File(dir, "extract.log").appendText(line)
        }
    }

    fun detectAbi(): String {
        val supported = Build.SUPPORTED_ABIS
        // Keep the system's preference order: x86_64 emulators may also advertise arm64-v8a.
        supported.firstOrNull { it == "arm64-v8a" || it == "x86_64" }?.let { return it }
        throw IllegalStateException("不支持的 ABI: ${supported.joinToString()}")
    }

    fun rootfsDir(context: Context): File = File(context.filesDir, "runtime/rootfs")

    private fun manifestSha(context: Context): String {
        val text = context.assets.open("runtime/manifest.json").bufferedReader().use { it.readText() }
        return JSONObject(text).getString("rootfsSha256")
    }

    fun isReady(context: Context): Boolean {
        return try {
            val rootfs = rootfsDir(context)
            val marker = File(rootfs, ".complete")
            rootfs.isDirectory && marker.isFile && marker.readText().trim() == manifestSha(context)
        } catch (_: Exception) {
            false
        }
    }

    fun extractIfNeeded(context: Context, onEntries: (Int) -> Unit, force: Boolean = false) {
        val abi = detectAbi()
        val sha = manifestSha(context)
        log(context, "extract start abi=$abi sha=${sha.take(12)}")
        val runtimeDir = File(context.filesDir, "runtime")
        runtimeDir.mkdirs()
        val target = rootfsDir(context)
        val backup = File(runtimeDir, "rootfs.old")
        // Recover a switch that was interrupted between the two renames.
        if (!target.isDirectory && backup.isDirectory) {
            runCatching { backup.renameTo(target) }
        }
        val oldMarker = File(target, ".complete")
        val ready = target.isDirectory && oldMarker.isFile && oldMarker.readText().trim() == sha
        if (ready) {
            if (backup.exists()) runCatching { backup.deleteRecursively() }
            if (!force) return
        }

        val tmp = File(runtimeDir, "rootfs.tmp")
        if (tmp.exists()) tmp.deleteRecursively()
        tmp.mkdirs()
        val basePath = tmp.canonicalFile.toPath()
        var count = 0
        log(context, "opening asset runtime/rootfs-$abi.tar.xz")
        context.assets.open("runtime/rootfs-$abi.tar.xz").use { raw ->
            log(context, "asset opened")
            XZInputStream(raw).use { xz ->
                log(context, "xz stream created")
                TarArchiveInputStream(xz).use { tar ->
                    log(context, "tar stream created")
                    var entry = tar.nextEntry
                    val buffer = ByteArray(128 * 1024)
                    while (entry != null) {
                        if (count == 0) log(context, "first entry: ${entry.name} dir=${entry.isDirectory} sym=${entry.isSymbolicLink}")
                        var name = entry.name.replace('\\', '/')
                        while (name.startsWith("./")) name = name.substring(2)
                        name = name.trimStart('/')
                        if (name.isNotEmpty() && name != ".") {
                            val out = File(tmp, name)
                            val outPath = out.toPath().toAbsolutePath().normalize()
                            if (!outPath.startsWith(basePath)) {
                                throw IllegalStateException("运行时包含不安全的路径: ${entry.name}")
                            }
                            if (entry.isDirectory) {
                                out.mkdirs()
                                runCatching { Os.chmod(out.absolutePath, entry.mode and 0x1FF) }
                            } else if (entry.isSymbolicLink) {
                                out.parentFile?.mkdirs()
                                if (out.exists() || Files.isSymbolicLink(out.toPath())) out.delete()
                                Files.createSymbolicLink(out.toPath(), Paths.get(entry.linkName))
                            } else if (entry.isLink) {
                                val linkTarget = File(tmp, entry.linkName.trimStart('.', '/'))
                                if (linkTarget.isFile && !out.exists()) {
                                    out.parentFile?.mkdirs()
                                    runCatching { Files.createLink(out.toPath(), linkTarget.toPath()) }
                                        .onFailure { linkTarget.copyTo(out, overwrite = true) }
                                }
                            } else if (entry.isFile) {
                                out.parentFile?.mkdirs()
                                if (out.exists()) out.delete()
                                FileOutputStream(out).use { fos ->
                                    var n = tar.read(buffer)
                                    while (n > 0) {
                                        fos.write(buffer, 0, n)
                                        n = tar.read(buffer)
                                    }
                                }
                                runCatching { Os.chmod(out.absolutePath, entry.mode and 0x1FF) }
                            }
                            count++
                            if (count % 200 == 0) {
                                log(context, "entries=$count last=$name")
                                onEntries(count)
                            }
                        }
                        entry = tar.nextEntry
                    }
                }
            }
        }
        File(tmp, ".complete").writeText(sha)
        log(context, "extracted entries=$count, finalizing")
        onEntries(count)
        // Atomic-ish switch: keep the old runtime until the new one is fully
        // extracted, then swap by rename. A crash between renames is recovered
        // at the start of the next extraction attempt.
        if (backup.exists()) backup.deleteRecursively()
        if (target.exists()) {
            if (!target.renameTo(backup)) {
                throw IllegalStateException("无法备份旧运行时，未切换")
            }
        }
        if (!tmp.renameTo(target)) {
            runCatching { if (backup.exists() && !target.exists()) backup.renameTo(target) }
            throw IllegalStateException("无法完成运行时目录切换，已恢复旧运行时")
        }
        runCatching { backup.deleteRecursively() }
        log(context, "finalized")
    }
}
