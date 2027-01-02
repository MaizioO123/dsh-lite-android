package com.dshlite.preview

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

/**
 * Repair PRoot --link2symlink backings left by older app layouts.
 *
 * PRoot stores a faked hard link through two files next to the first name:
 * a session log at <dir>/session.v4.jsonl.zstd becomes a symlink to
 * <dir>/.l2s.session.v4.jsonl.zstd0001, which points to the final file
 * <dir>/.l2s.session.v4.jsonl.zstd0001.0001. That co-located layout is
 * inside the same rootfs directory or bind mount as the visible name, so
 * PRoot's path translation can resolve it on every read.
 *
 * 0.12.x kept one shared store at <rootfs>/root/.l2s, and 0.13.0 moved it to
 * files/userdata/l2s with PROOT_L2S_DIR set. The 0.13.0 location is outside
 * the rootfs and outside every bind mount that exposes user data. PRoot's
 * lstat() emulation still reports a faked link as a regular file, but
 * open()/read() cannot translate the host-absolute target and fail with
 * ENOENT. DSH then cannot list the session even though the bytes exist.
 *
 * This migration converts every visible symlink whose target lies inside a
 * legacy shared store into a regular file, then removes the store once no
 * live references remain. The app no longer sets PROOT_L2S_DIR, so new PRoot
 * links use the default co-located layout and stay persistent inside
 * files/userdata alongside the data they represent.
 */
object L2sStore {
    const val LEGACY_GUEST_PATH = "root/.l2s"
    private const val LEGACY_USERDATA_DIR = "l2s"
    private const val MATERIALIZE_PREFIX = ".l2s-materialize-"
    private val lock = Any()

    data class Migration(
        val migrated: Boolean = false,
        val materializedLinks: Int = 0,
        val removedStores: Int = 0,
        val skippedLinks: Int = 0,
        val remainingLiveLinks: Int = 0,
    )

    fun prepare(context: Context): Migration = synchronized(lock) {
        materializeLegacy(RuntimeInstaller.rootfsDir(context), UserData.rootDir(context))
    }

    /**
     * Pure filesystem entry point for tests and diagnostics.
     *
     * [rootfs] is the current runtime rootfs and [userDataRoot] is
     * files/userdata. Both the old rootfs store and the 0.13.0 userdata store
     * are considered. Idempotent: after a successful run no legacy store or
     * reference remains, so later calls return immediately.
     */
    fun materializeLegacy(rootfs: File, userDataRoot: File): Migration = synchronized(lock) {
        val stores = legacyStores(rootfs, userDataRoot)
        if (stores.isEmpty()) return Migration()
        if (stores.all { isEmptyDirectory(it.path) }) {
            // Runtime packs up to 0.13.0 contain an empty root/.l2s
            // placeholder. Remove it without scanning potentially large user
            // data; there is nothing in an empty store to materialize.
            var removed = 0
            for (store in stores) {
                if (deleteTreeNoFollow(store.path)) removed++
            }
            return Migration(migrated = removed > 0, removedStores = removed)
        }

        val materialized = IntArray(1)
        val skipped = IntArray(1)
        materializeIn(userDataRoot, stores, ignoreErrors = false, materialized, skipped)
        materializeIn(rootfs, stores, ignoreErrors = true, materialized, skipped)

        val userLive = IntArray(1)
        val rootLive = IntArray(1)
        countLiveLinks(userDataRoot, stores, ignoreErrors = false, userLive)
        countLiveLinks(rootfs, stores, ignoreErrors = true, rootLive)

        if (userLive[0] > 0) {
            throw IllegalStateException(
                "旧 .l2s 中仍有 ${userLive[0]} 个用户数据链接未能实体化，已保留旧目录并停止启动",
            )
        }

        var removed = 0
        val remaining = userLive[0] + rootLive[0]
        if (remaining == 0) {
            for (store in stores) {
                if (deleteTreeNoFollow(store.path)) removed++
            }
        }
        Migration(
            migrated = true,
            materializedLinks = materialized[0],
            removedStores = removed,
            skippedLinks = skipped[0],
            remainingLiveLinks = remaining,
        )
    }

    /** A legacy shared store and the path spellings its links may use. */
    private class Store(
        val path: Path,
        val absolute: Path,
        val canonical: Path,
    )

    private fun legacyStores(rootfs: File, userDataRoot: File): List<Store> {
        val candidates = listOf(
            File(rootfs, LEGACY_GUEST_PATH),
            File(userDataRoot, LEGACY_USERDATA_DIR),
        )
        val stores = ArrayList<Store>()
        for (candidate in candidates) {
            val path = candidate.toPath()
            if (Files.isSymbolicLink(path)) {
                throw IllegalStateException("旧 .l2s 是符号链接，拒绝迁移：${candidate.absolutePath}")
            }
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) continue
            if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                throw IllegalStateException("旧 .l2s 不是目录：${candidate.absolutePath}")
            }
            val absolute = path.toAbsolutePath().normalize()
            val canonical = runCatching { path.toRealPath() }.getOrDefault(absolute)
            stores += Store(path, absolute, canonical)
        }
        return stores
    }

    private fun isInside(path: Path, store: Store): Boolean =
        path.startsWith(store.absolute) || path.startsWith(store.canonical)

    private fun isInsideAnyStore(path: Path, stores: List<Store>): Boolean =
        stores.any { isInside(path, it) }

    private fun isEmptyDirectory(path: Path): Boolean =
        runCatching { path.toFile().list()?.isEmpty() == true }.getOrDefault(false)

    private fun storeOfLink(link: Path, stores: List<Store>): Store? {
        val raw = Files.readSymbolicLink(link)
        val target = (if (raw.isAbsolute) raw else link.parent.resolve(raw)).normalize()
        return stores.firstOrNull { isInside(target, it) }
    }

    private fun materializeIn(
        root: File,
        stores: List<Store>,
        ignoreErrors: Boolean,
        materialized: IntArray,
        skipped: IntArray,
    ) {
        val rootPath = root.toPath().toAbsolutePath().normalize()
        if (!Files.exists(rootPath, LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(rootPath, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (isInsideAnyStore(dir.toAbsolutePath().normalize(), stores)) {
                    return FileVisitResult.SKIP_SUBTREE
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isSymbolicLink && storeOfLink(file, stores) != null) {
                    try {
                        if (materializeLink(file, skipped)) materialized[0]++
                    } catch (e: IOException) {
                        if (!ignoreErrors) throw e
                        skipped[0]++
                    }
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                if (ignoreErrors) return FileVisitResult.CONTINUE
                throw exc
            }
        })
    }

    /**
     * Replace one visible fake link with the bytes of its final file. The
     * target is resolved by the host, which follows the intermediate symlink
     * inside the legacy store. The replacement is atomic link by link.
     */
    private fun materializeLink(link: Path, skipped: IntArray): Boolean {
        val parent = link.parent ?: throw IllegalStateException("符号链接没有父目录：$link")
        val raw = Files.readSymbolicLink(link)
        val target = (if (raw.isAbsolute) raw else parent.resolve(raw)).normalize()
        if (!Files.exists(target)) {
            skipped[0]++
            return false
        }
        if (!Files.isRegularFile(target)) {
            skipped[0]++
            return false
        }
        val tmp = parent.resolve(MATERIALIZE_PREFIX + UUID.randomUUID())
        try {
            Files.copy(
                target,
                tmp,
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.COPY_ATTRIBUTES,
            )
            val targetFile = target.toFile()
            val tmpFile = tmp.toFile()
            tmpFile.setLastModified(targetFile.lastModified())
            if (targetFile.canExecute()) tmpFile.setExecutable(true, false)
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
            return true
        } finally {
            runCatching { Files.deleteIfExists(tmp) }
        }
    }

    /** Count visible symlinks into a legacy store whose final file still exists. */
    private fun countLiveLinks(
        root: File,
        stores: List<Store>,
        ignoreErrors: Boolean,
        live: IntArray,
    ) {
        val rootPath = root.toPath().toAbsolutePath().normalize()
        if (!Files.exists(rootPath, LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(rootPath, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (isInsideAnyStore(dir.toAbsolutePath().normalize(), stores)) {
                    return FileVisitResult.SKIP_SUBTREE
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isSymbolicLink && storeOfLink(file, stores) != null) {
                    val raw = Files.readSymbolicLink(file)
                    val target = (if (raw.isAbsolute) raw else file.parent.resolve(raw)).normalize()
                    if (Files.exists(target)) live[0]++
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                if (ignoreErrors) return FileVisitResult.CONTINUE
                throw exc
            }
        })
    }

    private fun deleteTreeNoFollow(root: Path): Boolean {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return true
        var ok = true
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (!Files.deleteIfExists(file)) ok = false
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc == null && !Files.deleteIfExists(dir)) ok = false
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                ok = false
                return FileVisitResult.CONTINUE
            }
        })
        return ok && !Files.exists(root, LinkOption.NOFOLLOW_LINKS)
    }
}
