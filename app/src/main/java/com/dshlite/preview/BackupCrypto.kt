package com.dshlite.preview

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Optional password-based encryption for DSH Lite userdata backups.
 *
 * File layout (all integers big-endian):
 *   magic "DSHLITE-ENC" | version (1 byte) | iterations (int) |
 *   salt length (int) | iv length (int) | salt (16 bytes) | iv (12 bytes) |
 *   AES-256-GCM ciphertext of the complete ZIP + 16-byte tag
 *
 * The complete header is authenticated as AAD. Each backup gets a fresh random
 * salt and GCM nonce. The password is never stored. Plain ZIP backups remain
 * readable by the restore path; this class only handles encrypted files.
 */
object BackupCrypto {
    private val MAGIC = "DSHLITE-ENC".toByteArray(Charsets.US_ASCII)
    private const val VERSION: Byte = 1
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val ITERATIONS = 200_000
    private const val MIN_ITERATIONS = 100_000
    private const val MAX_ITERATIONS = 2_000_000
    private const val KDF = "PBKDF2WithHmacSHA256"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    const val MIN_PASSWORD_CHARS = 8

    class BackupPasswordException(message: String) : Exception(message)

    /** True when [file] starts with a supported encrypted-backup header. */
    fun isEncrypted(file: File): Boolean {
        if (!file.isFile) return false
        return try {
            FileInputStream(file).use { input ->
                val prefix = readUpTo(input, MAGIC.size + 1)
                prefix.size == MAGIC.size + 1 &&
                    prefix.copyOfRange(0, MAGIC.size).contentEquals(MAGIC) &&
                    prefix[MAGIC.size] == VERSION
            }
        } catch (_: IOException) {
            false
        }
    }

    /**
     * Write the header to [output] and return a stream that encrypts everything
     * written to it. Closing the returned stream writes the GCM tag and closes
     * [output]. The password array is read synchronously for key derivation.
     */
    fun encryptingStream(output: OutputStream, password: CharArray): OutputStream {
        if (password.isEmpty()) throw IllegalArgumentException("备份口令不能为空")
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val header = buildHeader(ITERATIONS, salt, iv)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            deriveKey(password, salt, ITERATIONS),
            GCMParameterSpec(TAG_BITS, iv),
        )
        cipher.updateAAD(header)
        output.write(header)
        output.flush()
        return AeadOutputStream(output, cipher)
    }

    /**
     * Decrypt [input] into [output]. On a wrong password or any ciphertext /
     * header modification, throw [BackupPasswordException]; callers must not
     * restore the partially written [output] in that case.
     */
    fun decryptFile(input: File, output: File, password: CharArray) {
        FileInputStream(input).use { source ->
            val header = readHeader(source)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                deriveKey(password, header.salt, header.iterations),
                GCMParameterSpec(TAG_BITS, header.iv),
            )
            cipher.updateAAD(header.bytes)
            try {
                FileOutputStream(output).use { sink ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val n = source.read(buffer)
                        if (n < 0) break
                        val plain = cipher.update(buffer, 0, n)
                        if (plain != null && plain.isNotEmpty()) sink.write(plain)
                    }
                    val tail = cipher.doFinal()
                    if (tail.isNotEmpty()) sink.write(tail)
                }
            } catch (e: AEADBadTagException) {
                throw BackupPasswordException("口令错误或备份文件已损坏")
            } catch (e: GeneralSecurityException) {
                throw BackupPasswordException("口令错误或备份文件已损坏")
            }
        }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            val factory = SecretKeyFactory.getInstance(KDF)
            return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun buildHeader(iterations: Int, salt: ByteArray, iv: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(MAGIC)
        out.write(VERSION.toInt())
        DataOutputStream(out).use { data ->
            data.writeInt(iterations)
            data.writeInt(salt.size)
            data.writeInt(iv.size)
            data.write(salt)
            data.write(iv)
        }
        return out.toByteArray()
    }

    private data class Header(
        val bytes: ByteArray,
        val salt: ByteArray,
        val iv: ByteArray,
        val iterations: Int,
    )

    private fun readHeader(input: InputStream): Header {
        val prefix = readUpTo(input, MAGIC.size + 1)
        if (prefix.size != MAGIC.size + 1 ||
            !prefix.copyOfRange(0, MAGIC.size).contentEquals(MAGIC) ||
            prefix[MAGIC.size] != VERSION
        ) {
            throw IllegalArgumentException("不是支持的加密备份文件")
        }
        val fields = readUpTo(input, 12)
        if (fields.size != 12) throw IllegalArgumentException("加密备份头不完整")
        val data = DataInputStream(ByteArrayInputStream(fields))
        val iterations = data.readInt()
        val saltLength = data.readInt()
        val ivLength = data.readInt()
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS ||
            saltLength != SALT_BYTES || ivLength != IV_BYTES
        ) {
            throw IllegalArgumentException("加密备份头参数不受支持")
        }
        val salt = readUpTo(input, saltLength)
        val iv = readUpTo(input, ivLength)
        if (salt.size != saltLength || iv.size != ivLength) {
            throw IllegalArgumentException("加密备份头不完整")
        }
        val header = ByteArrayOutputStream().apply {
            write(prefix)
            write(fields)
            write(salt)
            write(iv)
        }.toByteArray()
        return Header(header, salt, iv, iterations)
    }

    private fun readUpTo(input: InputStream, count: Int): ByteArray {
        val result = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = input.read(result, offset, count - offset)
            if (n < 0) break
            offset += n
        }
        return if (offset == count) result else result.copyOf(offset)
    }

    private class AeadOutputStream(
        private val sink: OutputStream,
        private val cipher: Cipher,
    ) : OutputStream() {
        private var closed = false

        override fun write(b: Int) {
            write(byteArrayOf(b.toByte()), 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (closed) throw IOException("stream closed")
            if (len == 0) return
            val out = cipher.update(b, off, len)
            if (out != null && out.isNotEmpty()) sink.write(out)
        }

        override fun flush() {
            sink.flush()
        }

        override fun close() {
            if (closed) return
            closed = true
            try {
                val tail = cipher.doFinal()
                if (tail.isNotEmpty()) sink.write(tail)
                sink.flush()
            } finally {
                sink.close()
            }
        }
    }
}
