package com.dshlite.preview

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.security.PublicKey
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * A user-supplied runtime update pack:
 *
 *   manifest.json
 *   manifest.sig
 *   rootfs-<abi>.tar.xz
 *
 * manifest.sig must be a valid ECDSA P-256 signature over the exact manifest
 * bytes; the rootfs must match manifest.json's size and SHA-256. Only the
 * rootfs is replaced; native PRoot libraries stay bundled with the APK.
 */
class RuntimePack private constructor(
    private val zip: ZipFile,
    private val rootfsEntry: ZipEntry,
    val spec: RuntimeSpec,
) : Closeable {
    /** Verify the compressed rootfs before extraction. */
    fun verifyRootfs(): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        zip.getInputStream(rootfsEntry).use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
                total += n
                if (total > spec.rootfsBytes) return false
            }
        }
        if (total != spec.rootfsBytes) return false
        val got = digest.digest().joinToString("") {
            (it.toInt() and 0xff).toString(16).padStart(2, '0')
        }
        return got == spec.rootfsSha256
    }

    fun openRootfs(): InputStream =
        zip.getInputStream(rootfsEntry) ?: throw IllegalStateException("运行时包中的 rootfs 无法读取")

    override fun close() {
        zip.close()
    }

    companion object {
        const val MANIFEST_ENTRY = "manifest.json"
        private const val MAX_MANIFEST_BYTES = 64 * 1024
        private const val MAX_SIGNATURE_BYTES = 4 * 1024

        /**
         * Open and validate the manifest. Throws IllegalArgumentException with a
         * user-facing message for malformed/foreign packs.
         */
        fun open(file: File, expectedAbi: String, publicKey: PublicKey? = null): RuntimePack {
            val zip = try {
                ZipFile(file)
            } catch (e: Exception) {
                throw IllegalArgumentException("不是有效的运行时更新包（ZIP）：${e.message ?: e.javaClass.simpleName}")
            }
            try {
                val manifestEntry = zip.getEntry(MANIFEST_ENTRY)
                    ?: throw IllegalArgumentException("运行时包缺少 manifest.json")
                if (manifestEntry.isDirectory) throw IllegalArgumentException("运行时包的 manifest.json 不合法")
                if (manifestEntry.size > MAX_MANIFEST_BYTES) {
                    throw IllegalArgumentException("运行时包的 manifest.json 过大")
                }
                val manifestBytes = readEntryBytes(zip, manifestEntry, MAX_MANIFEST_BYTES, "manifest.json")
                val signatureEntry = zip.getEntry(RuntimeSignature.SIGNATURE_ENTRY)
                    ?: throw IllegalArgumentException("运行时包缺少签名文件 manifest.sig")
                if (signatureEntry.isDirectory) throw IllegalArgumentException("运行时包的 manifest.sig 不合法")
                if (signatureEntry.size > MAX_SIGNATURE_BYTES) {
                    throw IllegalArgumentException("运行时包的 manifest.sig 过大")
                }
                val signature = readEntryBytes(
                    zip, signatureEntry, MAX_SIGNATURE_BYTES, RuntimeSignature.SIGNATURE_ENTRY,
                ).toString(Charsets.UTF_8)
                if (!RuntimeSignature.verify(manifestBytes, signature, publicKey ?: RuntimeSignature.builtInPublicKey())) {
                    throw IllegalArgumentException("运行时包签名校验失败（manifest.json 被修改、签名不匹配或不受信任）")
                }
                val json = manifestBytes.toString(Charsets.UTF_8)
                val spec = try {
                    RuntimeSpec.parse(json)
                } catch (e: Exception) {
                    throw IllegalArgumentException("运行时包 manifest.json 解析失败：${e.message ?: e.javaClass.simpleName}")
                }
                spec.validate(expectedAbi)?.let { throw IllegalArgumentException(it) }
                val rootfs = zip.getEntry(spec.rootfs)
                    ?: throw IllegalArgumentException("运行时包缺少 ${spec.rootfs}")
                if (rootfs.isDirectory) throw IllegalArgumentException("运行时包的 rootfs 不是文件")
                return RuntimePack(zip, rootfs, spec)
            } catch (e: Throwable) {
                runCatching { zip.close() }
                throw e
            }
        }

        private fun readEntryBytes(zip: ZipFile, entry: ZipEntry, max: Int, name: String): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            zip.getInputStream(entry).use { input ->
                val buf = ByteArray(4096)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > max) throw IllegalArgumentException("运行时包的 $name 过大")
                    out.write(buf, 0, n)
                }
            }
            return out.toByteArray()
        }
    }
}
