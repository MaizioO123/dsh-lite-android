package com.dshlite.preview

import android.content.Context
import android.system.Os
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Full backup of the persistent DSH user data (dsh + workspace), as a ZIP.
 * The caller may wrap the output stream with [BackupCrypto] for password
 * encryption; plain ZIP output remains supported. The engine must be stopped
 * by the caller.
 *
 * Symlinks and the executable bit are recorded in the manifest because a ZIP
 * stream alone cannot preserve them; restore only accepts symlinks that stay
 * inside the restored tree. Paths are validated against ZipSlip traversal.
 *
 * A symlink that points outside its exported dsh/ or workspace/ root (notably
 * PRoot's .l2s hard-link store, whether it lives in the runtime rootfs or in
 * files/userdata/l2s) cannot be restored as a portable link: it would depend
 * on data outside the backup. If its target exists, export the target's actual
 * bytes under the link path instead.
 */
object DataBackup {
    private const val MANIFEST = "dsh-lite-backup.json"
    private const val FORMAT = 1
    private const val OLD_SUFFIX = ".old"
    private const val STAGING_SUFFIX = ".importing"

    data class Info(
        val createdAt: String,
        val appVersion: String,
        val entries: Int,
        val symlinks: Int,
        val executables: Int,
        val dereferenced: Int = 0,
        val skippedDangling: Int = 0,
    )

    enum class RestoreScope {
        ALL,
        SETTINGS_LOGIN,
        WORKSPACE,
    }

    data class Preview(
        val createdAt: String,
        val appVersion: String,
        val files: Int,
        val directories: Int,
        val settingsFiles: Int,
        val workspaceFiles: Int,
        val sessionFiles: Int,
        val hasCredentials: Boolean,
        val hasProfiles: Boolean,
        val hasWorkspace: Boolean,
    )

    private fun oldDir(root: File): File = File(root.parentFile, root.name + OLD_SUFFIX)
    private fun stagingDir(root: File): File = File(root.parentFile, root.name + STAGING_SUFFIX)

    /** Recover a restore that crashed between the two directory renames. */
    @Synchronized
    fun recoverInterrupted(root: File) {
        val parent = root.parentFile ?: return
        val old = File(parent, root.name + OLD_SUFFIX)
        val staging = File(parent, root.name + STAGING_SUFFIX)
        if (!root.isDirectory && old.isDirectory) {
            runCatching { old.renameTo(root) }
        }
        if (root.isDirectory && old.isDirectory) {
            runCatching { deleteTreeNoFollow(old) }
        }
        if (staging.exists()) runCatching { deleteTreeNoFollow(staging) }
    }

    /**
     * Inspect a plain (already-decrypted for .dshenc) backup without touching
     * userdata. The caller handles password decryption before this call.
     */
    fun inspect(zipFile: File): Preview {
        ZipFile(zipFile).use { zip ->
            val manifest = readManifest(zip)
            if (manifest.optInt("format", -1) != FORMAT) {
                throw IllegalArgumentException("不支持的备份格式（format=${manifest.optInt("format", -1)}）")
            }
            var files = 0
            var directories = 0
            var settings = 0
            var workspace = 0
            var sessions = 0
            var hasCredentials = false
            var hasProfiles = false
            var hasWorkspace = false
            val enumEntries = zip.entries()
            while (enumEntries.hasMoreElements()) {
                val entry = enumEntries.nextElement()
                val name = entry.name
                if (name == MANIFEST) continue
                if (!isSafeRelative(name)) throw IllegalArgumentException("备份包含不安全的路径：$name")
                if (!name.startsWith("dsh/") && !name.startsWith("workspace/")) {
                    throw IllegalArgumentException("备份包含未知文件：$name")
                }
                if (entry.isDirectory || name.endsWith("/")) {
                    directories++
                    if (name == "workspace/") hasWorkspace = true
                } else {
                    files++
                    if (isSettingsPath(name)) {
                        settings++
                        if (name == "dsh/.credentials.yaml") hasCredentials = true
                        if (name.startsWith("dsh/profiles/")) hasProfiles = true
                    }
                    if (name.startsWith("workspace/")) {
                        workspace++
                        hasWorkspace = true
                    }
                    if (name.startsWith("dsh/sessions/")) sessions++
                }
            }
            return Preview(
                createdAt = manifest.optString("createdAt"),
                appVersion = manifest.optString("appVersion"),
                files = files,
                directories = directories,
                settingsFiles = settings,
                workspaceFiles = workspace,
                sessionFiles = sessions,
                hasCredentials = hasCredentials,
                hasProfiles = hasProfiles,
                hasWorkspace = hasWorkspace,
            )
        }
    }

    private fun readManifest(zip: ZipFile): JSONObject {
        val manifestEntry = zip.getEntry(MANIFEST)
            ?: throw IllegalArgumentException("不是 DSH Lite 备份：缺少 $MANIFEST")
        if (manifestEntry.isDirectory) throw IllegalArgumentException("备份清单不合法")
        val manifestText = zip.getInputStream(manifestEntry).use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(4096)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > 256 * 1024) throw IllegalArgumentException("备份清单过大")
                out.write(buf, 0, n)
            }
            out.toString(Charsets.UTF_8.name())
        }
        return try {
            JSONObject(manifestText)
        } catch (e: Exception) {
            throw IllegalArgumentException("备份清单解析失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun export(context: Context, output: OutputStream, root: File): Info {
        val dsh = File(root, "dsh")
        val workspace = File(root, "workspace")
        dsh.mkdirs()
        workspace.mkdirs()
        val symlinks = JSONObject()
        val executables = JSONArray()
        val written = intArrayOf(0)
        val symlinkCount = intArrayOf(0)
        val execCount = intArrayOf(0)
        val dereferencedCount = intArrayOf(0)
        val skippedCount = intArrayOf(0)
        val dshBase = dsh.canonicalFile.toPath()
        val workspaceBase = workspace.canonicalFile.toPath()
        val createdAt = Instant.now().toString()
        val appVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
        }.getOrDefault("?")
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("dsh/"))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("workspace/"))
            zip.closeEntry()
            addTree(zip, dsh, "dsh", dshBase, symlinks, executables, written, symlinkCount, execCount, dereferencedCount, skippedCount)
            addTree(zip, workspace, "workspace", workspaceBase, symlinks, executables, written, symlinkCount, execCount, dereferencedCount, skippedCount)
            val manifest = JSONObject().apply {
                put("format", FORMAT)
                put("createdAt", createdAt)
                put("appVersion", appVersion)
                put("includesWorkspace", true)
                put("symlinks", symlinks)
                put("executables", executables)
                put("dereferencedSymlinks", dereferencedCount[0])
                put("skippedDanglingSymlinks", skippedCount[0])
            }.toString(2)
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(manifest.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return Info(
            createdAt, appVersion, written[0], symlinkCount[0], execCount[0],
            dereferencedCount[0], skippedCount[0],
        )
    }

    private fun addTree(
        zip: ZipOutputStream,
        dir: File,
        prefix: String,
        rootBase: Path,
        symlinks: JSONObject,
        executables: JSONArray,
        written: IntArray,
        symlinkCount: IntArray,
        execCount: IntArray,
        dereferencedCount: IntArray,
        skippedCount: IntArray,
    ) {
        val children = dir.listFiles()?.sortedBy { it.name } ?: return
        for (child in children) {
            val rel = "$prefix/${child.name}"
            val path = child.toPath()
            if (Files.isSymbolicLink(path)) {
                val target = runCatching { Files.readSymbolicLink(path).toString() }.getOrNull() ?: continue
                val rawPath = Paths.get(target)
                val resolved = (if (rawPath.isAbsolute) rawPath else child.parentFile.toPath().resolve(rawPath))
                    .normalize()
                val inside = resolved.startsWith(rootBase)
                val stored = if (rawPath.isAbsolute) {
                    child.parentFile.toPath().relativize(resolved).toString()
                } else {
                    target
                }
                if (Files.exists(resolved)) {
                    if (inside) {
                        // Absolute in-tree links are rewritten relative so a
                        // backup can be restored at a different location.
                        symlinks.put(rel, stored)
                        symlinkCount[0]++
                    } else {
                        if (addDereferenced(
                            zip, resolved.toFile(), rel, rootBase, symlinks, executables,
                            written, symlinkCount, execCount, dereferencedCount, skippedCount,
                        )) dereferencedCount[0]++
                    }
                } else if (inside) {
                    symlinks.put(rel, stored)
                    symlinkCount[0]++
                } else {
                    // A dangling external link cannot be made portable. Do
                    // not emit an absolute link that restore must reject; keep
                    // a count so callers can tell the user bytes were skipped.
                    skippedCount[0]++
                }
                continue
            }
            if (child.isDirectory) {
                zip.putNextEntry(ZipEntry("$rel/"))
                zip.closeEntry()
                addTree(
                    zip, child, rel, rootBase, symlinks, executables, written,
                    symlinkCount, execCount, dereferencedCount, skippedCount,
                )
            } else if (child.isFile) {
                addFile(zip, child, rel, executables, written, execCount)
            }
        }
    }

    /** Export an external symlink target's bytes under the link's path. */
    private fun addDereferenced(
        zip: ZipOutputStream,
        target: File,
        rel: String,
        rootBase: Path,
        symlinks: JSONObject,
        executables: JSONArray,
        written: IntArray,
        symlinkCount: IntArray,
        execCount: IntArray,
        dereferencedCount: IntArray,
        skippedCount: IntArray,
    ): Boolean {
        if (target.isDirectory) {
            zip.putNextEntry(ZipEntry("$rel/"))
            zip.closeEntry()
            addTree(
                zip, target, rel, rootBase, symlinks, executables, written,
                symlinkCount, execCount, dereferencedCount, skippedCount,
            )
            return true
        } else if (target.isFile) {
            addFile(zip, target, rel, executables, written, execCount)
            return true
        } else {
            skippedCount[0]++
            return false
        }
    }

    private fun addFile(
        zip: ZipOutputStream,
        file: File,
        rel: String,
        executables: JSONArray,
        written: IntArray,
        execCount: IntArray,
    ) {
        zip.putNextEntry(ZipEntry(rel))
        file.inputStream().use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                zip.write(buf, 0, n)
            }
        }
        zip.closeEntry()
        written[0]++
        if (runCatching { (Os.stat(file.absolutePath).st_mode and 0x49) != 0 }.getOrDefault(false)) {
            executables.put(rel)
            execCount[0]++
        }
    }

    /** Restore a complete backup ZIP into [root]. The previous root is restored on error. */
    fun restore(zipFile: File, root: File, onProgress: (Int) -> Unit = {}): Info =
        restoreScoped(zipFile, root, RestoreScope.ALL, onProgress)

    /**
     * Restore all or one selected scope. Selective restore starts from the
     * current userdata (hard-linked where possible), removes only the selected
     * paths, overlays those paths from the backup, then performs the same atomic
     * root swap. Unselected files, sessions and workspace therefore survive.
     */
    fun restoreScoped(
        zipFile: File,
        root: File,
        scope: RestoreScope,
        onProgress: (Int) -> Unit = {},
    ): Info {
        val parent = root.parentFile ?: throw IllegalArgumentException("用户数据目录没有父目录")
        if (!parent.isDirectory && !parent.mkdirs()) throw IllegalStateException("无法创建用户数据父目录")
        recoverInterrupted(root)
        val staging = File(parent, root.name + STAGING_SUFFIX)
        if (staging.exists()) deleteTreeNoFollow(staging)
        if (!staging.mkdirs()) throw IllegalStateException("无法创建用户数据恢复目录")
        if (scope != RestoreScope.ALL) {
            copyCurrentForSelective(root, staging)
            removeSelectedFromStaging(staging, scope)
        }
        val stagingBase = staging.canonicalFile.toPath()
        val symlinks = ArrayList<Pair<String, String>>()
        val executables = HashSet<String>()
        var entries = 0
        var createdAt = ""
        var appVersion = ""
        var manifestSymlinks = 0
        try {
            ZipFile(zipFile).use { zip ->
                val manifest = readManifest(zip)
                if (manifest.optInt("format", -1) != FORMAT) {
                    throw IllegalArgumentException("不支持的备份格式（format=${manifest.optInt("format", -1)}）")
                }
                createdAt = manifest.optString("createdAt")
                appVersion = manifest.optString("appVersion")
                manifest.optJSONArray("executables")?.let { array ->
                    for (i in 0 until array.length()) {
                        val path = array.optString(i)
                        if (isSafeRelative(path)) executables.add(path)
                    }
                }
                manifest.optJSONObject("symlinks")?.let { objectValue ->
                    for (key in objectValue.keys()) {
                        val target = objectValue.optString(key)
                        if (!isSafeRelative(key) || target.isEmpty() || target.startsWith("/") || target.contains('\u0000')) {
                            throw IllegalArgumentException("备份包含不安全的符号链接：$key")
                        }
                        val linkFile = resolveInside(stagingBase, key) ?: throw IllegalArgumentException("备份包含不安全的符号链接：$key")
                        val parentPath = linkFile.parentFile?.toPath()
                            ?: throw IllegalArgumentException("备份符号链接路径不合法：$key")
                        val resolvedTarget = parentPath.resolve(target).normalize()
                        if (!resolvedTarget.startsWith(stagingBase)) {
                            throw IllegalArgumentException("备份符号链接指向恢复目录之外：$key")
                        }
                        if (inScope(key, scope)) symlinks.add(key to target)
                    }
                }
                manifestSymlinks = symlinks.size
                val enumEntries = zip.entries()
                while (enumEntries.hasMoreElements()) {
                    val entry = enumEntries.nextElement()
                    val name = entry.name
                    if (name == MANIFEST) continue
                    if (!isSafeRelative(name)) throw IllegalArgumentException("备份包含不安全的路径：$name")
                    if (!name.startsWith("dsh/") && !name.startsWith("workspace/")) {
                        throw IllegalArgumentException("备份包含未知文件：$name")
                    }
                    if (!inScope(name, scope)) continue
                    val out = resolveInside(stagingBase, name)
                        ?: throw IllegalArgumentException("备份包含不安全的路径：$name")
                    if (entry.isDirectory || name.endsWith("/")) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        if (out.exists() || Files.isSymbolicLink(out.toPath())) deleteTreeNoFollow(out)
                        zip.getInputStream(entry).use { input ->
                            FileOutputStream(out).use { fos ->
                                val buf = ByteArray(256 * 1024)
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    fos.write(buf, 0, n)
                                }
                            }
                        }
                        runCatching { Os.chmod(out.absolutePath, if (executables.contains(name)) 0x1C0 else 0x180) }
                        entries++
                        if (entries % 100 == 0) onProgress(entries)
                    }
                }
            }
            val dsh = File(staging, "dsh")
            if (scope == RestoreScope.ALL && !dsh.isDirectory) {
                throw IllegalArgumentException("备份缺少 dsh/ 目录")
            }
            dsh.mkdirs()
            File(staging, "workspace").mkdirs()
            // Links are created only after all regular files/dirs, so a link
            // can never redirect a later extraction outside the staging dir.
            for ((rel, target) in symlinks) {
                val linkFile = resolveInside(stagingBase, rel)
                    ?: throw IllegalArgumentException("备份包含不安全的符号链接：$rel")
                linkFile.parentFile?.mkdirs()
                if (linkFile.exists() || Files.isSymbolicLink(linkFile.toPath())) {
                    throw IllegalArgumentException("备份中的符号链接与文件冲突：$rel")
                }
                Files.createSymbolicLink(linkFile.toPath(), Paths.get(target))
            }
            val old = File(parent, root.name + OLD_SUFFIX)
            if (old.exists()) deleteTreeNoFollow(old)
            val hadTarget = root.exists()
            if (hadTarget && !root.renameTo(old)) {
                throw IllegalStateException("无法备份当前用户数据，导入取消")
            }
            if (!staging.renameTo(root)) {
                runCatching { if (hadTarget && old.isDirectory && !root.exists()) old.renameTo(root) }
                throw IllegalStateException("无法切换到恢复后的用户数据，已保留旧数据")
            }
            runCatching { deleteTreeNoFollow(old) }
            onProgress(entries)
            return Info(createdAt, appVersion, entries, manifestSymlinks, executables.size)
        } catch (e: Throwable) {
            runCatching {
                if (staging.exists()) deleteTreeNoFollow(staging)
                val old = File(parent, root.name + OLD_SUFFIX)
                if (!root.exists() && old.isDirectory) old.renameTo(root)
            }
            throw e
        }
    }

    private fun isSafeRelative(name: String): Boolean {
        if (name.isEmpty() || name.startsWith("/") || name.contains('\\') || name.contains('\u0000')) return false
        val parts = name.trimEnd('/').split('/')
        return parts.isNotEmpty() && parts.none { it.isEmpty() || it == "." || it == ".." }
    }

    private fun isSettingsPath(name: String): Boolean {
        val rel = name.trimEnd('/')
        return rel == "dsh/.credentials.yaml" ||
            rel == "dsh/.anonymous-user-id" ||
            rel == "dsh/profiles" ||
            rel.startsWith("dsh/profiles/")
    }

    private fun inScope(name: String, scope: RestoreScope): Boolean {
        if (scope == RestoreScope.ALL) return true
        val rel = name.trimEnd('/')
        return when (scope) {
            RestoreScope.ALL -> true
            RestoreScope.SETTINGS_LOGIN -> rel == "dsh" || isSettingsPath(rel)
            RestoreScope.WORKSPACE -> rel == "workspace" || rel.startsWith("workspace/")
        }
    }

    /** Hard-link current data into staging where possible; never follow symlinks. */
    private fun copyCurrentForSelective(source: File, staging: File) {
        if (!source.isDirectory) return
        source.listFiles()?.forEach { child ->
            copyTreeEntry(child, File(staging, child.name))
        }
    }

    private fun copyTreeEntry(source: File, destination: File) {
        val sourcePath = source.toPath()
        if (Files.isSymbolicLink(sourcePath)) {
            destination.parentFile?.mkdirs()
            if (Files.isSymbolicLink(destination.toPath()) || destination.exists()) deleteTreeNoFollow(destination)
            Files.createSymbolicLink(destination.toPath(), Files.readSymbolicLink(sourcePath))
        } else if (source.isDirectory) {
            destination.mkdirs()
            source.listFiles()?.forEach { child ->
                copyTreeEntry(child, File(destination, child.name))
            }
        } else if (source.isFile) {
            destination.parentFile?.mkdirs()
            val linked = runCatching { Files.createLink(destination.toPath(), sourcePath) }.isSuccess
            if (!linked) {
                source.copyTo(destination, overwrite = true)
                runCatching { Os.chmod(destination.absolutePath, Os.stat(source.absolutePath).st_mode and 0x1FF) }
            }
        }
    }

    private fun removeSelectedFromStaging(staging: File, scope: RestoreScope) {
        when (scope) {
            RestoreScope.SETTINGS_LOGIN -> {
                deleteTreeNoFollow(File(staging, "dsh/.credentials.yaml"))
                deleteTreeNoFollow(File(staging, "dsh/.anonymous-user-id"))
                deleteTreeNoFollow(File(staging, "dsh/profiles"))
            }
            RestoreScope.WORKSPACE -> deleteTreeNoFollow(File(staging, "workspace"))
            RestoreScope.ALL -> Unit
        }
    }

    /** Delete a tree without following symlinked directories out of it. */
    private fun deleteTreeNoFollow(file: File) {
        val path = file.toPath()
        if (Files.isSymbolicLink(path)) {
            runCatching { Files.deleteIfExists(path) }
            return
        }
        if (file.isDirectory) {
            file.listFiles()?.forEach { deleteTreeNoFollow(it) }
        }
        runCatching { Files.deleteIfExists(path) }
    }

    private fun resolveInside(base: Path, name: String): File? {
        val rel = name.trimEnd('/')
        val target = base.resolve(rel).normalize()
        if (!target.startsWith(base)) return null
        return target.toFile()
    }
}
