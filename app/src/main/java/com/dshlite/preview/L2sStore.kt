package com.dshlite.preview

import android.content.Context
import android.system.Os
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

/**
 * Persistent backing store for PRoot's --link2symlink.
 *
 * PROOT_L2S_DIR is a host path, and faked hard links store absolute host
 * paths into it. DSH keeps some session / attachment bytes in this store.
 * It must therefore live in files/userdata (outside replaceable rootfs).
 *
 * Upgrading from 0.12.x: the old store was <rootfs>/root/.l2s and userdata
 * symlinks point at that absolute host path. [prepare] copies the store into
 * files/userdata/l2s, rewrites every symlink in userdata and the current rootfs
 * to the new prefix, verifies no references remain, and only then removes the
 * legacy directory. Existing links on disk are replaced atomically link by link.
 */
object L2sStore {
    const val LEGACY_GUEST_PATH = "root/.l2s"
    private const val DIR_NAME = "l2s"
    private val lock = Any()

    data class Migration(
        val migrated: Boolean = false,
        val copiedFiles: Int = 0,
        val rewrittenLinks: Int = 0,
        val legacyRemoved: Boolean = false,
    )

    fun dir(context: Context): File = File(UserData.rootDir(context), DIR_NAME)

    /**
     * Ensure the persistent store exists and migrate a legacy rootfs store.
     * Call while the engine is stopped (before engine launch or a runtime switch).
     */
    fun prepare(context: Context): Migration = synchronized(lock) {
        ensureDir(dir(context))
        migrateLegacyLocked(RuntimeInstaller.rootfsDir(context), UserData.rootDir(context))
    }

    /**
     * Pure filesystem entry point for tests and migration diagnostics. The
     * persistent store is always <userDataRoot>/l2s.
     */
    fun migrateLegacy(rootfs: File, userDataRoot: File): Migration = synchronized(lock) {
        migrateLegacyLocked(rootfs, userDataRoot)
    }

    private fun migrateLegacyLocked(rootfs: File, userDataRoot: File): Migration {
        val legacy = File(rootfs, LEGACY_GUEST_PATH)
        val target = File(userDataRoot, DIR_NAME)
        val legacyPath = legacy.toPath()
        if (!legacy.exists() && !Files.isSymbolicLink(legacyPath)) return Migration()
        if (Files.isSymbolicLink(legacyPath)) {
            throw IllegalStateException("旧 .l2s 是符号链接，拒绝迁移：${legacy.absolutePath}")
        }
        if (!legacy.isDirectory) {
            throw IllegalStateException("旧 .l2s 不是目录：${legacy.absolutePath}")
        }
        if (legacy.listFiles().isNullOrEmpty()) return Migration()

        ensureDir(target)
        val copied = IntArray(1)
        copyChildren(legacy, target, copied)

        val mappings = pathMappings(legacy, target)
        val rewritten = IntArray(1)
        rewriteLinks(userDataRoot, mappings, rewritten, skip = null, ignoreErrors = false)
        // The rootfs is replaceable runtime. PRoot's bind placeholders (for
        // example rootfs/system) can intentionally be unreadable; a failure to
        // scan one of them must not block userdata migration or engine launch.
        rewriteLinks(
            rootfs,
            mappings,
            rewritten,
            skip = legacy.toPath().toAbsolutePath().normalize(),
            ignoreErrors = true,
        )

        val remaining = countLegacyLinks(userDataRoot, mappings, skip = null, ignoreErrors = false) +
            countLegacyLinks(
                rootfs,
                mappings,
                skip = legacy.toPath().toAbsolutePath().normalize(),
                ignoreErrors = true,
            )
        if (remaining > 0) {
            throw IllegalStateException(
                "迁移 .l2s 后仍有 $remaining 个符号链接指向旧目录，未删除旧数据",
            )
        }

        val removed = deleteTreeNoFollow(legacy.toPath())
        return Migration(
            migrated = true,
            copiedFiles = copied[0],
            rewrittenLinks = rewritten[0],
            legacyRemoved = removed,
        )
    }

    private fun ensureDir(dir: File) {
        val path = dir.toPath()
        if (Files.isSymbolicLink(path) || (dir.exists() && !dir.isDirectory)) {
            throw IllegalStateException("持久 .l2s 路径不是目录：${dir.absolutePath}")
        }
        if (!dir.isDirectory && !dir.mkdirs()) {
            throw IllegalStateException("无法创建持久 .l2s 目录：${dir.absolutePath}")
        }
        runCatching { Os.chmod(dir.absolutePath, 0x1C0) } // 0700
    }

    private fun copyChildren(source: File, target: File, copied: IntArray) {
        val children = source.listFiles()
            ?: throw IllegalStateException("无法读取旧 .l2s：${source.absolutePath}")
        for (child in children.sortedBy { it.name }) {
            val dst = File(target, child.name)
            val srcPath = child.toPath()
            val dstPath = dst.toPath()
            when {
                Files.isSymbolicLink(srcPath) -> {
                    if (existsNoFollow(dstPath)) {
                        if (!Files.isSymbolicLink(dstPath)) {
                            throw IllegalStateException("迁移 .l2s 发生文件类型冲突：${dst.absolutePath}")
                        }
                    } else {
                        Files.createSymbolicLink(dstPath, Files.readSymbolicLink(srcPath))
                    }
                }
                child.isDirectory -> {
                    if (Files.isSymbolicLink(dstPath) || (dst.exists() && !dst.isDirectory)) {
                        throw IllegalStateException("迁移 .l2s 发生文件类型冲突：${dst.absolutePath}")
                    }
                    if (!dst.isDirectory && !dst.mkdirs()) {
                        throw IllegalStateException("无法创建目录：${dst.absolutePath}")
                    }
                    copyChildren(child, dst, copied)
                }
                child.isFile -> copyRegularFile(child, dst, copied)
                else -> throw IllegalStateException("旧 .l2s 含不支持的条目：${child.absolutePath}")
            }
        }
    }

    private fun copyRegularFile(source: File, target: File, copied: IntArray) {
        val srcPath = source.toPath()
        val dstPath = target.toPath()
        if (existsNoFollow(dstPath)) {
            if (Files.isSymbolicLink(dstPath) || !target.isFile || target.length() != source.length()) {
                throw IllegalStateException("迁移 .l2s 发生文件冲突：${target.absolutePath}")
            }
            return
        }
        val tmp = File(target.parentFile, ".l2s-copy-${UUID.randomUUID()}")
        try {
            Files.copy(srcPath, tmp.toPath(), StandardCopyOption.REPLACE_EXISTING)
            tmp.setLastModified(source.lastModified())
            if (source.canExecute()) tmp.setExecutable(true, false)
            try {
                Files.move(tmp.toPath(), dstPath, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), dstPath)
            }
            copied[0]++
        } finally {
            runCatching { if (tmp.exists()) tmp.delete() }
        }
    }

    private fun rewriteLinks(
        root: File,
        mappings: List<Pair<Path, Path>>,
        rewritten: IntArray,
        skip: Path?,
        ignoreErrors: Boolean,
    ) {
        if (!root.exists()) return
        Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (skip != null && (dir.toAbsolutePath().normalize() == skip || dir.toAbsolutePath().normalize().startsWith(skip))) {
                    return FileVisitResult.SKIP_SUBTREE
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isSymbolicLink && rewriteLink(file, mappings)) rewritten[0]++
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: java.io.IOException): FileVisitResult {
                if (ignoreErrors) return FileVisitResult.CONTINUE
                throw exc
            }
        })
    }

    private fun rewriteLink(link: Path, mappings: List<Pair<Path, Path>>): Boolean {
        val raw = Files.readSymbolicLink(link)
        val rawText = raw.toString()

        if (raw.isAbsolute) {
            for ((oldPrefix, newPrefix) in mappings) {
                val oldText = oldPrefix.toString()
                if (rawText == oldText || rawText.startsWith(oldText + File.separator)) {
                    val suffix = rawText.substring(oldText.length)
                    replaceSymlink(link, newPrefix.toString() + suffix)
                    return true
                }
            }
        }

        val resolved = (if (raw.isAbsolute) raw else link.parent?.resolve(raw))?.normalize() ?: return false
        for ((oldPrefix, newPrefix) in mappings) {
            if (resolved.startsWith(oldPrefix)) {
                val suffix = oldPrefix.relativize(resolved)
                val newResolved = newPrefix.resolve(suffix)
                val target = if (raw.isAbsolute) {
                    newResolved.toString()
                } else {
                    link.parent.relativize(newResolved).toString()
                }
                replaceSymlink(link, target)
                return true
            }
        }
        return false
    }

    private fun replaceSymlink(link: Path, target: String) {
        val parent = link.parent ?: throw IllegalStateException("符号链接没有父目录：$link")
        val tmp = parent.resolve(".l2s-relink-${UUID.randomUUID()}")
        Files.createSymbolicLink(tmp, Paths.get(target))
        try {
            try {
                Files.move(
                    tmp,
                    link,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, link, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            runCatching { Files.deleteIfExists(tmp) }
        }
    }

    private fun countLegacyLinks(
        root: File,
        mappings: List<Pair<Path, Path>>,
        skip: Path?,
        ignoreErrors: Boolean,
    ): Int {
        if (!root.exists()) return 0
        val count = IntArray(1)
        Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (skip != null && (dir.toAbsolutePath().normalize() == skip || dir.toAbsolutePath().normalize().startsWith(skip))) {
                    return FileVisitResult.SKIP_SUBTREE
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isSymbolicLink && pointsIntoLegacy(file, mappings)) count[0]++
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: java.io.IOException): FileVisitResult {
                if (ignoreErrors) return FileVisitResult.CONTINUE
                throw exc
            }
        })
        return count[0]
    }

    private fun pointsIntoLegacy(link: Path, mappings: List<Pair<Path, Path>>): Boolean {
        val raw = Files.readSymbolicLink(link)
        if (raw.isAbsolute) {
            val rawText = raw.toString()
            if (mappings.any { (oldPrefix, _) ->
                    val oldText = oldPrefix.toString()
                    rawText == oldText || rawText.startsWith(oldText + File.separator)
                }) return true
        }
        val resolved = (if (raw.isAbsolute) raw else link.parent?.resolve(raw))?.normalize() ?: return false
        return mappings.any { (oldPrefix, _) -> resolved.startsWith(oldPrefix) }
    }

    private fun pathMappings(legacy: File, target: File): List<Pair<Path, Path>> {
        val pairs = listOf(
            legacy.toPath().toAbsolutePath().normalize() to target.toPath().toAbsolutePath().normalize(),
            legacy.canonicalFile.toPath().toAbsolutePath().normalize() to target.canonicalFile.toPath().toAbsolutePath().normalize(),
        )
        return pairs.distinct()
    }

    private fun existsNoFollow(path: Path): Boolean = Files.exists(path, LinkOption.NOFOLLOW_LINKS)

    private fun deleteTreeNoFollow(root: Path): Boolean {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return true
        var ok = true
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (!Files.deleteIfExists(file)) ok = false
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: java.io.IOException?): FileVisitResult {
                if (exc == null && !Files.deleteIfExists(dir)) ok = false
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: java.io.IOException): FileVisitResult {
                ok = false
                return FileVisitResult.CONTINUE
            }
        })
        return ok && !Files.exists(root, LinkOption.NOFOLLOW_LINKS)
    }
}
