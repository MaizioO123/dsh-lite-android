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
 * Full backup of the persistent DSH user data (dsh + workspace), as a plain
 * ZIP. The engine must be stopped by the caller.
 *
 * Symlinks and the executable bit are recorded in the manifest because a ZIP
 * stream alone cannot preserve them; restore only accepts symlinks that stay
 * inside the restored tree. Paths are validated against ZipSlip traversal.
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
            runCatching { old.deleteRecursively() }
        }
        if (staging.exists()) runCatching { staging.deleteRecursively() }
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
        val createdAt = Instant.now().toString()
        val appVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
        }.getOrDefault("?")
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("dsh/"))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("workspace/"))
            zip.closeEntry()
            addTree(zip, dsh, "dsh", symlinks, executables, written, symlinkCount, execCount)
            addTree(zip, workspace, "workspace", symlinks, executables, written, symlinkCount, execCount)
            val manifest = JSONObject().apply {
                put("format", FORMAT)
                put("createdAt", createdAt)
                put("appVersion", appVersion)
                put("includesWorkspace", true)
                put("symlinks", symlinks)
                put("executables", executables)
            }.toString(2)
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(manifest.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return Info(createdAt, appVersion, written[0], symlinkCount[0], execCount[0])
    }

    private fun addTree(
        zip: ZipOutputStream,
        dir: File,
        prefix: String,
        symlinks: JSONObject,
        executables: JSONArray,
        written: IntArray,
        symlinkCount: IntArray,
        execCount: IntArray,
    ) {
        val children = dir.listFiles()?.sortedBy { it.name } ?: return
        for (child in children) {
            val rel = "$prefix/${child.name}"
            val path = child.toPath()
            if (Files.isSymbolicLink(path)) {
                val target = runCatching { Files.readSymbolicLink(path).toString() }.getOrNull() ?: continue
                symlinks.put(rel, target)
                symlinkCount[0]++
                continue
            }
            if (child.isDirectory) {
                zip.putNextEntry(ZipEntry("$rel/"))
                zip.closeEntry()
                addTree(zip, child, rel, symlinks, executables, written, symlinkCount, execCount)
            } else if (child.isFile) {
                zip.putNextEntry(ZipEntry(rel))
                child.inputStream().use { input ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        zip.write(buf, 0, n)
                    }
                }
                zip.closeEntry()
                written[0]++
                if (runCatching { (Os.stat(child.absolutePath).st_mode and 0x49) != 0 }.getOrDefault(false)) {
                    executables.put(rel)
                    execCount[0]++
                }
            }
        }
    }

    /** Restore a backup ZIP into [root]. The previous root is restored on error. */
    fun restore(zipFile: File, root: File, onProgress: (Int) -> Unit = {}): Info {
        val parent = root.parentFile ?: throw IllegalArgumentException("用户数据目录没有父目录")
        if (!parent.isDirectory && !parent.mkdirs()) throw IllegalStateException("无法创建用户数据父目录")
        recoverInterrupted(root)
        val staging = File(parent, root.name + STAGING_SUFFIX)
        if (staging.exists()) staging.deleteRecursively()
        if (!staging.mkdirs()) throw IllegalStateException("无法创建用户数据恢复目录")
        val stagingBase = staging.canonicalFile.toPath()
        val symlinks = ArrayList<Pair<String, String>>()
        val executables = HashSet<String>()
        var entries = 0
        var createdAt = ""
        var appVersion = ""
        var manifestSymlinks = 0
        try {
            ZipFile(zipFile).use { zip ->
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
                val manifest = try {
                    JSONObject(manifestText)
                } catch (e: Exception) {
                    throw IllegalArgumentException("备份清单解析失败：${e.message ?: e.javaClass.simpleName}")
                }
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
                        symlinks.add(key to target)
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
                    val out = resolveInside(stagingBase, name)
                        ?: throw IllegalArgumentException("备份包含不安全的路径：$name")
                    if (entry.isDirectory || name.endsWith("/")) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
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
            if (!dsh.isDirectory) throw IllegalArgumentException("备份缺少 dsh/ 目录")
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
            if (old.exists()) old.deleteRecursively()
            val hadTarget = root.exists()
            if (hadTarget && !root.renameTo(old)) {
                throw IllegalStateException("无法备份当前用户数据，导入取消")
            }
            if (!staging.renameTo(root)) {
                runCatching { if (hadTarget && old.isDirectory && !root.exists()) old.renameTo(root) }
                throw IllegalStateException("无法切换到恢复后的用户数据，已保留旧数据")
            }
            runCatching { old.deleteRecursively() }
            onProgress(entries)
            return Info(createdAt, appVersion, entries, manifestSymlinks, executables.size)
        } catch (e: Throwable) {
            runCatching {
                if (staging.exists()) staging.deleteRecursively()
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

    private fun resolveInside(base: Path, name: String): File? {
        val rel = name.trimEnd('/')
        val target = base.resolve(rel).normalize()
        if (!target.startsWith(base)) return null
        return target.toFile()
    }
}
