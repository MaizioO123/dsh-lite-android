package com.dshlite.preview

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Random
import java.util.UUID

class BackupCryptoTest {
    private lateinit var parent: File

    @Before
    fun setUp() {
        parent = Files.createTempDirectory("backup-crypto-test-").toFile()
    }

    @After
    fun tearDown() {
        runCatching { parent.deleteRecursively() }
    }

    private fun encrypt(plain: ByteArray, password: String): File {
        val file = File(parent, "backup-${UUID.randomUUID()}.dshenc")
        file.outputStream().use { raw ->
            BackupCrypto.encryptingStream(raw, password.toCharArray()).use { it.write(plain) }
        }
        return file
    }

    @Test
    fun roundTripsLargeBinaryPayloadAndCreatesDistinctCiphertexts() {
        val plain = ByteArray(600_000).also { Random(42).nextBytes(it) }
        val password = "correct horse battery staple"
        val first = encrypt(plain, password)
        val second = encrypt(plain, password)

        assertTrue(BackupCrypto.isEncrypted(first))
        assertFalse(first.readBytes().contentEquals(second.readBytes()))
        val decrypted = File(parent, "decrypted.bin")
        BackupCrypto.decryptFile(first, decrypted, password.toCharArray())
        assertArrayEquals(plain, decrypted.readBytes())
    }

    @Test
    fun rejectsWrongPassword() {
        val encrypted = encrypt("secret session bytes".toByteArray(), "correct horse battery")
        val decrypted = File(parent, "wrong-password.bin")
        assertThrows(BackupCrypto.BackupPasswordException::class.java) {
            BackupCrypto.decryptFile(encrypted, decrypted, "wrong password".toCharArray())
        }
    }

    @Test
    fun detectsCiphertextTamperingAndTruncation() {
        val encrypted = encrypt("secret session bytes".toByteArray(), "correct horse battery")
        val bytes = encrypted.readBytes()

        val tampered = File(parent, "tampered.dshenc")
        val changed = bytes.copyOf()
        changed[changed.size - 1] = (changed.last().toInt() xor 1).toByte()
        tampered.writeBytes(changed)
        assertThrows(BackupCrypto.BackupPasswordException::class.java) {
            BackupCrypto.decryptFile(tampered, File(parent, "tampered-out.bin"), "correct horse battery".toCharArray())
        }

        val truncated = File(parent, "truncated.dshenc")
        truncated.writeBytes(bytes.copyOf(bytes.size - 1))
        assertThrows(BackupCrypto.BackupPasswordException::class.java) {
            BackupCrypto.decryptFile(truncated, File(parent, "truncated-out.bin"), "correct horse battery".toCharArray())
        }
    }

    @Test
    fun plainZipIsNotMistakenForEncryptedBackup() {
        val plain = File(parent, "plain.zip").apply { writeBytes(byteArrayOf(0x50, 0x4b, 0x03, 0x04)) }
        assertFalse(BackupCrypto.isEncrypted(plain))
    }
}
