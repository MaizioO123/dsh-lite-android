package com.dshlite.preview

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class RuntimePackInstrumentedTest {
    private lateinit var base: Context
    private lateinit var parent: File
    private lateinit var fake: Context
    private val abi = RuntimeInstaller.detectAbi()
    private val signingKey: KeyPair by lazy {
        KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
    }

    @Before
    fun setUp() {
        base = ApplicationProvider.getApplicationContext()
        parent = File(base.cacheDir, "runtime-pack-test-${UUID.randomUUID()}")
        val files = File(parent, "files").apply { mkdirs() }
        fake = object : ContextWrapper(base) {
            override fun getFilesDir(): File = files
        }
    }

    @After
    fun tearDown() {
        runCatching { parent.deleteRecursively() }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
            (it.toInt() and 0xff).toString(16).padStart(2, '0')
        }

    private fun tarXz(): ByteArray {
        val rootfs = ByteArrayOutputStream()
        XZOutputStream(rootfs, LZMA2Options(0)).use { xz ->
            TarArchiveOutputStream(xz).use { tar ->
                for ((name, text) in listOf(
                    "opt/node/bin/node" to "node",
                    "opt/dsh/node_modules/@deepseek-ai/dsh/package.json" to "{}",
                    "usr/local/bin/dsh" to "shim",
                )) {
                    val data = text.toByteArray()
                    val entry = TarArchiveEntry(name).apply {
                        mode = 0b110100100 // 0644
                        size = data.size.toLong()
                    }
                    tar.putArchiveEntry(entry)
                    tar.write(data)
                    tar.closeArchiveEntry()
                }
            }
        }
        return rootfs.toByteArray()
    }

    private fun createPack(
        label: String,
        rootfs: ByteArray,
        corruptHash: Boolean = false,
        signed: Boolean = true,
    ): Pair<File, RuntimeSpec> {
        val spec = RuntimeSpec(
            schema = 1,
            runtimeVersion = "test-$label",
            abi = abi,
            dshVersion = label,
            nodeVersion = "24.22.3",
            ubuntuVersion = "24.04.5",
            prootVersion = "5.1.107.106",
            rootfs = "rootfs-$abi.tar.xz",
            rootfsSha256 = if (corruptHash) "0".repeat(64) else sha256(rootfs),
            rootfsBytes = rootfs.size.toLong(),
        )
        val manifestBytes = spec.toJson().toByteArray()
        val zipFile = File(parent, "pack-$label.zip")
        ZipOutputStream(zipFile.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifestBytes)
            zip.closeEntry()
            if (signed) {
                val signer = Signature.getInstance("SHA256withECDSA")
                signer.initSign(signingKey.private)
                signer.update(manifestBytes)
                val signature = Base64.getEncoder().encodeToString(signer.sign())
                zip.putNextEntry(ZipEntry(RuntimeSignature.SIGNATURE_ENTRY))
                zip.write(signature.toByteArray(Charsets.US_ASCII))
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry(spec.rootfs))
            zip.write(rootfs)
            zip.closeEntry()
        }
        return zipFile to spec
    }

    @Test
    fun parsesValidatesAndRoundTripsSpec() {
        val rootfs = tarXz()
        val (_, spec) = createPack("0.4.0-rc.2", rootfs)
        val parsed = RuntimeSpec.parse(spec.toJson())
        assertEquals(spec, parsed)
        assertTrue(parsed.validate(abi) == null)
        assertFalse(parsed.copy(abi = "mips").validate(abi) == null)
    }

    @Test
    fun importsRuntimeAndKeepsItWhenAnotherPackFails() {
        val rootfs = tarXz().let { xz ->
            // Use a distinct rootfs for the second pack too, so only the
            // manifest hash decides success/failure.
            xz
        }
        // Simulate DSH userdata holding a PRoot link2symlink link into the
        // legacy runtime-rootfs link store. Importing a pack must migrate the
        // bytes and rewrite the link before replacing rootfs.
        val oldTarget = File(
            RuntimeInstaller.rootfsDir(fake),
            "root/.l2s/.l2s.session.v4.jsonl.zstd.0123456789ab.tmp0001",
        ).apply {
            parentFile!!.mkdirs()
            writeText("old session bytes")
        }
        val oldRootfs = RuntimeInstaller.rootfsDir(fake)
        File(oldRootfs, ".complete").writeText("old-runtime")
        val userLink = File(fake.filesDir, "userdata/dsh/sessions/project/session-1/session.v4.jsonl.zstd")
        userLink.parentFile!!.mkdirs()
        Files.createSymbolicLink(userLink.toPath(), oldTarget.toPath())

        val (goodZip, goodSpec) = createPack("good", rootfs)
        val installed = RuntimeInstaller.importRuntimeZip(fake, goodZip, {}, signingKey.public)
        assertEquals("good", installed.dshVersion)
        assertEquals(goodSpec, RuntimeInstaller.currentSpec(fake))
        assertTrue(RuntimeInstaller.isReady(fake))
        assertTrue(RuntimeInstaller.isImportedRuntime(fake))
        assertTrue(File(RuntimeInstaller.rootfsDir(fake), "opt/node/bin/node").isFile)
        val persistentStore = L2sStore.dir(fake)
        assertEquals("old session bytes", File(persistentStore, oldTarget.name).readText())
        assertEquals("old session bytes", userLink.readText())
        assertTrue(Files.readSymbolicLink(userLink.toPath()).toString().startsWith(persistentStore.absolutePath))
        assertFalse(File(RuntimeInstaller.rootfsDir(fake), "root/.l2s/${oldTarget.name}").exists())

        val (badZip, _) = createPack("bad", rootfs, corruptHash = true)
        try {
            RuntimeInstaller.importRuntimeZip(fake, badZip, {}, signingKey.public)
            fail("corrupted pack should be rejected")
        } catch (_: Exception) {
            // expected
        }
        assertEquals("good", RuntimeInstaller.currentSpec(fake).dshVersion)
        assertTrue(RuntimeInstaller.isReady(fake))
        assertTrue(File(RuntimeInstaller.rootfsDir(fake), "usr/local/bin/dsh").isFile)

        val pack = RuntimePack.open(goodZip, abi, signingKey.public).use { opened ->
            assertEquals("good", opened.spec.dshVersion)
            assertTrue(opened.verifyRootfs())
            opened.spec
        }
        assertEquals("good", pack.dshVersion)
    }

    @Test
    fun rejectsUnsignedRuntimePack() {
        val (unsignedZip, _) = createPack("unsigned", tarXz(), signed = false)
        var rejected = false
        try {
            RuntimePack.open(unsignedZip, abi, signingKey.public)
        } catch (e: IllegalArgumentException) {
            rejected = true
            assertTrue(e.message.orEmpty().contains("签名"))
        }
        assertTrue(rejected)
    }
}
