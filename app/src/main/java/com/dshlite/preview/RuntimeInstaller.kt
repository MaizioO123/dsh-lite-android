package com.dshlite.preview

import android.content.Context
import android.os.Build
import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.security.PublicKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Extracts the bundled Ubuntu/Node/DSH rootfs into app-private storage.
 * The archive contains only directories, regular files and symlinks.
 *
 * The active runtime may also be replaced by a user-supplied zip pack without
 * reinstalling the APK. Only the rootfs is replaced by such packs; native PRoot
 * libraries remain part of the APK. `files/runtime/active-manifest.json`
 * records an imported runtime so it survives app restarts and APK updates
 * until the user explicitly rebuilds from the bundled runtime.
 */
object RuntimeInstaller {
    private const val ACTIVE_MANIFEST = "active-manifest.json"
    private const val BACKUP_DIR = "rootfs.old"
    private val lock = Any()

    private fun log(context: Context, message: String) {
        runCatching {
            val line = "[${SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())}] $message\n"
            LogFiles.append(File(File(context.filesDir, "logs"), "extract.log"), line, LogFiles.MAX_EXTRACT_LOG)
        }
    }

    fun detectAbi(): String {
        val supported = Build.SUPPORTED_ABIS
        // Keep the system's preference order: x86_64 emulators may also advertise arm64-v8a.
        supported.firstOrNull { it == "arm64-v8a" || it == "x86_64" }?.let { return it }
        throw IllegalStateException("不支持的 ABI: ${supported.joinToString()}")
    }

    fun rootfsDir(context: Context): File = File(context.filesDir, "runtime/rootfs")
    private fun runtimeDir(context: Context): File = File(context.filesDir, "runtime")
    private fun activeManifestFile(context: Context): File = File(runtimeDir(context), ACTIVE_MANIFEST)

    fun bundledSpec(context: Context): RuntimeSpec {
        val text = context.assets.open("runtime/manifest.json").bufferedReader().use { it.readText() }
        val spec = RuntimeSpec.parse(text)
        spec.validate(detectAbi())?.let { throw IllegalStateException(it) }
        return spec
    }

    /** Valid imported manifest, or null when absent/invalid/for another ABI. */
    fun activeSpec(context: Context): RuntimeSpec? {
        return try {
            val file = activeManifestFile(context)
            if (!file.isFile) return null
            val spec = RuntimeSpec.parse(file.readText())
            if (spec.validate(detectAbi()) != null) null else spec
        } catch (_: Exception) {
            null
        }
    }

    /** The runtime whose rootfs is actually installed and ready, if any. */
    fun installedSpec(context: Context): RuntimeSpec? {
        val rootfs = rootfsDir(context)
        if (!rootfs.isDirectory) return null
        val marker = File(rootfs, ".complete")
        if (!marker.isFile) return null
        val sha = runCatching { marker.readText().trim() }.getOrNull() ?: return null
        activeSpec(context)?.takeIf { it.rootfsSha256 == sha }?.let { return it }
        val bundled = runCatching { bundledSpec(context) }.getOrNull() ?: return null
        return bundled.takeIf { it.rootfsSha256 == sha }
    }

    fun isReady(context: Context): Boolean = installedSpec(context) != null

    /** Metadata shown in the UI: installed runtime, else the bundled manifest. */
    fun currentSpec(context: Context): RuntimeSpec =
        installedSpec(context) ?: bundledSpec(context)

    fun isImportedRuntime(context: Context): Boolean {
        val active = activeSpec(context) ?: return false
        val installed = installedSpec(context) ?: return false
        val bundled = runCatching { bundledSpec(context) }.getOrNull() ?: return false
        return active.rootfsSha256 == installed.rootfsSha256 &&
            active.rootfsSha256 != bundled.rootfsSha256
    }

    /**
     * Install/re-extract the APK-bundled runtime. A ready runtime is skipped
     * unless [force] is true. If an imported runtime is ready it is also left
     * untouched; "rebuild" (force) deliberately returns to the bundled one.
     */
    fun extractIfNeeded(context: Context, onEntries: (Int) -> Unit, force: Boolean = false) {
        synchronized(lock) {
            recoverInterruptedSwitch(context)
            migratePersistentStores(context)
            if (!force && isReady(context)) {
                cleanupOldBackup(context)
                log(context, "runtime already ready; skipping extraction")
                return
            }
            val spec = bundledSpec(context)
            log(context, "extract start abi=${detectAbi()} sha=${spec.rootfsSha256.take(12)} bundle")
            val tmp = extractToStaging(
                context, spec,
                openInput = { context.assets.open("runtime/${spec.rootfs}") },
                onEntries = onEntries,
                source = "asset",
            )
            try {
                commitBundled(context, tmp, spec)
                // Stale imported manifests must not shadow the bundled runtime.
                runCatching { activeManifestFile(context).delete() }
                log(context, "finalized bundled ${spec.runtimeVersion}")
            } catch (e: Throwable) {
                runCatching { tmp.deleteRecursively() }
                throw e
            }
        }
    }

    /**
     * Validate and install a runtime update pack. The caller must stop the
     * DSH engine first. On failure the old rootfs and active manifest are
     * restored; on success the old rootfs is removed. User data is untouched.
     */
    fun importRuntimeZip(context: Context, zipFile: File, onEntries: (Int) -> Unit): RuntimeSpec {
        return importRuntimeZip(context, zipFile, onEntries, null)
    }

    fun importRuntimeZip(
        context: Context,
        zipFile: File,
        onEntries: (Int) -> Unit,
        publicKey: PublicKey?,
    ): RuntimeSpec {
        synchronized(lock) {
            log(context, "import pack ${zipFile.name}")
            RuntimePack.open(zipFile, detectAbi(), publicKey).use { pack ->
                if (!pack.verifyRootfs()) {
                    throw IllegalStateException("运行时包校验失败：rootfs 的 SHA-256 或大小不匹配")
                }
                val spec = pack.spec
                recoverInterruptedSwitch(context)
                migratePersistentStores(context)
                val tmp = extractToStaging(
                    context, spec,
                    openInput = { pack.openRootfs() },
                    onEntries = onEntries,
                    source = "pack",
                )
                installImported(context, tmp, spec)
                log(context, "imported ${spec.runtimeVersion} dsh=${spec.dshVersion} sha=${spec.rootfsSha256.take(12)}")
                return spec
            }
        }
    }

    private fun recoverInterruptedSwitch(context: Context) {
        val target = rootfsDir(context)
        val backup = File(runtimeDir(context), BACKUP_DIR)
        if (!target.isDirectory && backup.isDirectory) {
            runCatching { backup.renameTo(target) }
        }
    }

    private fun cleanupOldBackup(context: Context) {
        val backup = File(runtimeDir(context), BACKUP_DIR)
        if (backup.exists()) runCatching { backup.deleteRecursively() }
    }

    /**
     * User data must be outside the runtime before any switch. This also
     * materializes PRoot faked links from legacy shared stores into regular
     * files before the old rootfs can disappear.
     */
    private fun migratePersistentStores(context: Context) {
        UserData.ensureMigrated(context)
        val migrated = L2sStore.prepare(context)
        if (migrated.migrated) {
            log(
                context,
                "l2s materialized for PRoot: links=${migrated.materializedLinks} " +
                    "storesRemoved=${migrated.removedStores} skipped=${migrated.skippedLinks} " +
                    "remaining=${migrated.remainingLiveLinks}",
            )
        }
    }

    private fun extractToStaging(
        context: Context,
        spec: RuntimeSpec,
        openInput: () -> InputStream,
        onEntries: (Int) -> Unit,
        source: String,
    ): File {
        val runtime = runtimeDir(context)
        runtime.mkdirs()
        val tmp = File(runtime, "rootfs.tmp")
        if (tmp.exists()) tmp.deleteRecursively()
        tmp.mkdirs()
        try {
            val basePath = tmp.canonicalFile.toPath()
            var count = 0
            log(context, "opening $source ${spec.rootfs}")
            openInput().use { raw ->
                XZInputStream(raw).use { xz ->
                    TarArchiveInputStream(xz).use { tar ->
                        var entry = tar.nextEntry
                        val buffer = ByteArray(256 * 1024)
                        while (entry != null) {
                            var name = entry.name.replace('\\', '/')
                            while (name.startsWith("./")) name = name.substring(2)
                            name = name.trimStart('/')
                            if (name.isNotEmpty() && name != ".") {
                                val out = File(tmp, name)
                                val outPath = out.toPath().toAbsolutePath().normalize()
                                if (!outPath.startsWith(basePath)) {
                                    throw IllegalStateException("运行时包含不安全的路径: ${entry.name}")
                                }
                                when {
                                    entry.isDirectory -> {
                                        out.mkdirs()
                                        runCatching { Os.chmod(out.absolutePath, entry.mode and 0x1FF) }
                                    }
                                    entry.isSymbolicLink -> {
                                        out.parentFile?.mkdirs()
                                        if (out.exists() || Files.isSymbolicLink(out.toPath())) out.delete()
                                        Files.createSymbolicLink(out.toPath(), Paths.get(entry.linkName))
                                    }
                                    entry.isLink -> {
                                        val linkTarget = File(tmp, entry.linkName.trimStart('.', '/'))
                                        if (linkTarget.isFile && !out.exists()) {
                                            out.parentFile?.mkdirs()
                                            runCatching { Files.createLink(out.toPath(), linkTarget.toPath()) }
                                                .onFailure { linkTarget.copyTo(out, overwrite = true) }
                                        }
                                    }
                                    entry.isFile -> {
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
            File(tmp, ".complete").writeText(spec.rootfsSha256)
            log(context, "extracted entries=$count, finalizing")
            onEntries(count)
            return tmp
        } catch (e: Throwable) {
            runCatching { tmp.deleteRecursively() }
            throw e
        }
    }

    private fun commitBundled(context: Context, tmp: File, spec: RuntimeSpec) {
        val runtime = runtimeDir(context)
        val target = rootfsDir(context)
        val backup = File(runtime, BACKUP_DIR)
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
        log(context, "switched to bundled ${spec.runtimeVersion}")
    }

    private fun installImported(context: Context, tmp: File, spec: RuntimeSpec) {
        val runtime = runtimeDir(context)
        val target = rootfsDir(context)
        val backup = File(runtime, BACKUP_DIR)
        val active = activeManifestFile(context)
        val oldManifest = runCatching { if (active.isFile) active.readText() else null }.getOrNull()
        if (backup.exists()) backup.deleteRecursively()
        var oldMoved = false
        try {
            if (target.exists()) {
                if (!target.renameTo(backup)) {
                    throw IllegalStateException("无法备份旧运行时，未切换")
                }
                oldMoved = true
            }
            if (!tmp.renameTo(target)) {
                if (oldMoved && backup.exists()) backup.renameTo(target)
                throw IllegalStateException("无法完成运行时目录切换，已恢复旧运行时")
            }
            writeActiveManifest(context, spec)
            runCatching { backup.deleteRecursively() }
            log(context, "switched to imported ${spec.runtimeVersion}")
        } catch (e: Throwable) {
            runCatching {
                if (tmp.exists()) tmp.deleteRecursively()
                if (oldMoved && backup.exists()) {
                    if (target.exists()) target.deleteRecursively()
                    backup.renameTo(target)
                } else if (!oldMoved && target.exists()) {
                    target.deleteRecursively()
                }
                if (oldManifest != null) active.writeText(oldManifest) else active.delete()
            }
            throw e
        }
    }

    private fun writeActiveManifest(context: Context, spec: RuntimeSpec) {
        val file = activeManifestFile(context)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(spec.toJson())
        if (!tmp.renameTo(file)) {
            runCatching { tmp.delete() }
            throw IllegalStateException("无法保存运行时清单 active-manifest.json")
        }
    }
}
