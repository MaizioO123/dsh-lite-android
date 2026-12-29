package com.dshlite.preview

import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

/**
 * PRoot's --link2symlink emulation keeps the real bytes for hard-linked guest
 * files in PROOT_L2S_DIR (root/.l2s inside the rootfs). DSH stores some of its
 * userdata as symlinks into that directory. The rootfs can be replaced by a
 * bundled rebuild or an imported runtime pack, so the store must be carried
 * into the new rootfs at the same absolute path; otherwise old userdata
 * symlinks become dangling even though files/userdata itself was untouched.
 */
object RuntimeL2s {
    const val GUEST_PATH = "root/.l2s"

    /**
     * Copy the old runtime's link store into [stagedRootfs]. The old rootfs is
     * left intact so the normal rootfs switch can still roll back to it.
     * Returns the number of files copied. Nothing is created when the old
     * runtime has no link store.
     */
    fun preserve(oldRootfs: File, stagedRootfs: File): Int {
        val source = File(oldRootfs, GUEST_PATH)
        if (!source.exists() && !Files.isSymbolicLink(source.toPath())) return 0
        if (!source.isDirectory) {
            throw IllegalStateException("旧运行时的链接存储不是目录：$GUEST_PATH")
        }
        val target = File(stagedRootfs, GUEST_PATH)
        if (target.exists() || Files.isSymbolicLink(target.toPath())) {
            target.deleteRecursively()
        }
        if (!target.mkdirs()) {
            throw IllegalStateException("无法创建运行时链接存储目录：$GUEST_PATH")
        }
        val copied = IntArray(1)
        copyDirectory(source, target, copied)
        return copied[0]
    }

    private fun copyDirectory(source: File, target: File, copied: IntArray) {
        val children = source.listFiles()
            ?: throw IllegalStateException("无法读取运行时链接存储：${source.absolutePath}")
        for (child in children) {
            val dst = File(target, child.name)
            val dstPath = dst.toPath()
            if (Files.isSymbolicLink(child.toPath())) {
                val link = Files.readSymbolicLink(child.toPath()).toString()
                if (Files.isSymbolicLink(dstPath) || dst.exists()) dst.deleteRecursively()
                Files.createSymbolicLink(dstPath, Paths.get(link))
            } else if (child.isDirectory) {
                if (!dst.mkdirs() && !dst.isDirectory) {
                    throw IllegalStateException("无法复制运行时链接存储目录：${dst.absolutePath}")
                }
                copyDirectory(child, dst, copied)
            } else if (child.isFile) {
                dst.parentFile?.mkdirs()
                child.copyTo(dst, overwrite = true)
                copied[0]++
            }
        }
    }
}
