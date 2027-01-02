package com.dshlite.preview

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class DataBackupInstrumentedTest {
    private lateinit var context: Context
    private lateinit var parent: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        parent = File(context.cacheDir, "backup-test-${UUID.randomUUID()}")
        parent.mkdirs()
    }

    @After
    fun tearDown() {
        runCatching { parent.deleteRecursively() }
    }

    @Test
    fun roundTripPreservesFilesSymlinksAndExecutableBit() {
        val root = File(parent, "userdata")
        val dsh = File(root, "dsh").apply { mkdirs() }
        val workspace = File(root, "workspace").apply { mkdirs() }
        File(dsh, "config.json").writeText("{\"ok\":true}")
        File(workspace, "note.txt").writeText("hello 备份")
        val bin = File(workspace, "bin").apply { mkdirs() }
        val script = File(bin, "run.sh").apply {
            writeText("#!/bin/sh\necho ok\n")
            setExecutable(true, false)
        }
        Files.createSymbolicLink(File(workspace, "note-link.txt").toPath(), Paths.get("note.txt"))

        val zipBytes = ByteArrayOutputStream().use { buffer ->
            val info = DataBackup.export(context, buffer, root)
            assertEquals(3, info.entries)
            assertEquals(1, info.symlinks)
            assertEquals(1, info.executables)
            buffer.toByteArray()
        }
        val zipFile = File(parent, "backup.zip").apply { writeBytes(zipBytes) }
        val restoredRoot = File(parent, "restored-userdata")

        val restored = DataBackup.restore(zipFile, restoredRoot)
        assertEquals(3, restored.entries)
        assertEquals(1, restored.symlinks)
        assertEquals("{\"ok\":true}", File(restoredRoot, "dsh/config.json").readText())
        assertEquals("hello 备份", File(restoredRoot, "workspace/note.txt").readText())
        assertTrue(File(restoredRoot, "workspace/bin/run.sh").canExecute())
        val link = File(restoredRoot, "workspace/note-link.txt").toPath()
        assertTrue(Files.isSymbolicLink(link))
        assertEquals("note.txt", Files.readSymbolicLink(link).toString())
    }

    @Test
    fun coLocatedProotL2sChainRoundTripsInsideTheBackup() {
        val root = File(parent, "userdata-colocated-l2s")
        val dsh = File(root, "dsh").apply { mkdirs() }
        File(root, "workspace").mkdirs()
        File(dsh, "config.json").writeText("{\"ok\":true}")
        val sessionDir = File(dsh, "sessions/project/session-1").apply { mkdirs() }
        val finalFile = File(sessionDir, ".l2s.session.v4.jsonl.zstd.8f3b1c2d.tmp0001.0001")
            .apply { writeText("co-located session bytes") }
        val intermediate = File(sessionDir, ".l2s.session.v4.jsonl.zstd.8f3b1c2d.tmp0001")
        Files.createSymbolicLink(intermediate.toPath(), Paths.get(finalFile.name))
        val sessionLink = File(sessionDir, "session.v4.jsonl.zstd")
        Files.createSymbolicLink(sessionLink.toPath(), Paths.get(intermediate.name))

        val zipFile = File(parent, "colocated-l2s-backup.zip")
        val info = zipFile.outputStream().use { out ->
            DataBackup.export(context, out, root)
        }
        // config.json plus the regular final l2s file; the two symlinks are
        // recorded in the manifest and stay inside the backup root.
        assertEquals(2, info.entries)
        assertEquals(2, info.symlinks)
        assertEquals(0, info.dereferenced)
        assertEquals(0, info.skippedDangling)

        val restoredRoot = File(parent, "restored-colocated-l2s")
        val restored = DataBackup.restore(zipFile, restoredRoot)
        assertEquals(2, restored.symlinks)
        val restoredLink = File(restoredRoot, "dsh/sessions/project/session-1/session.v4.jsonl.zstd")
        assertTrue(Files.isSymbolicLink(restoredLink.toPath()))
        assertTrue(restoredLink.isFile)
        assertEquals("co-located session bytes", restoredLink.readText())
        val restoredIntermediate = File(
            restoredRoot,
            "dsh/sessions/project/session-1/.l2s.session.v4.jsonl.zstd.8f3b1c2d.tmp0001",
        )
        assertTrue(Files.isSymbolicLink(restoredIntermediate.toPath()))
        assertEquals("co-located session bytes", restoredIntermediate.readText())
    }

    @Test
    fun rejectsPathTraversalAndKeepsOutsideDirectoryClean() {
        val root = File(parent, "userdata").apply { mkdirs() }
        val zipFile = File(parent, "evil.zip")
        ZipOutputStream(zipFile.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("dsh-lite-backup.json"))
            zip.write("{\"format\":1}".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("../evil.txt"))
            zip.write("evil".toByteArray())
            zip.closeEntry()
        }
        var failed = false
        try {
            DataBackup.restore(zipFile, root)
        } catch (_: Exception) {
            failed = true
        }
        assertTrue(failed)
        assertFalse(File(parent, "evil.txt").exists())
    }

    @Test
    fun externalSymlinkTargetIsExportedAsPortableFileContent() {
        val root = File(parent, "userdata")
        val dsh = File(root, "dsh").apply { mkdirs() }
        File(root, "workspace").mkdirs()
        File(dsh, "config.json").writeText("{\"ok\":true}")

        val external = File(parent, "runtime/rootfs/root/.l2s").apply { mkdirs() }
        val target = File(external, ".l2s.session.v4.jsonl.zstd.a4b4c609b5f3.tmp0001")
            .apply { writeText("old session bytes") }
        val sessionDir = File(dsh, "sessions/project/session-1").apply { mkdirs() }
        val link = File(sessionDir, "session.v4.jsonl.zstd")
        Files.createSymbolicLink(link.toPath(), target.toPath())
        val dangling = File(sessionDir, "missing-link")
        Files.createSymbolicLink(dangling.toPath(), File(external, "does-not-exist").toPath())

        val zipFile = File(parent, "external-link-backup.zip")
        val info = zipFile.outputStream().use { out ->
            DataBackup.export(context, out, root)
        }
        assertEquals(2, info.entries)
        assertEquals(0, info.symlinks)
        assertEquals(1, info.dereferenced)
        assertEquals(1, info.skippedDangling)

        // The backup must not depend on the runtime that supplied the bytes.
        assertTrue(target.delete())
        val restoredRoot = File(parent, "restored-external-userdata")
        val restored = DataBackup.restore(zipFile, restoredRoot)
        assertEquals(2, restored.entries)
        val restoredFile = File(restoredRoot, "dsh/sessions/project/session-1/session.v4.jsonl.zstd")
        assertTrue(restoredFile.isFile)
        assertFalse(Files.isSymbolicLink(restoredFile.toPath()))
        assertEquals("old session bytes", restoredFile.readText())
        assertFalse(File(restoredRoot, "dsh/sessions/project/session-1/missing-link").exists())
    }

    @Test
    fun persistentL2sUnderUserdataIsExportedAsPortableFileContent() {
        val root = File(parent, "userdata-persistent-l2s")
        val dsh = File(root, "dsh").apply { mkdirs() }
        File(root, "workspace").mkdirs()
        val store = File(root, "l2s").apply { mkdirs() }
        val target = File(store, ".l2s.session.v4.jsonl.zstd.8f3b1c2d.0001")
            .apply { writeText("persistent session bytes") }
        val sessionDir = File(dsh, "sessions/project/session-1").apply { mkdirs() }
        val link = File(sessionDir, "session.v4.jsonl.zstd")
        Files.createSymbolicLink(link.toPath(), target.toPath())

        val zipFile = File(parent, "persistent-l2s-backup.zip")
        val info = zipFile.outputStream().use { out ->
            DataBackup.export(context, out, root)
        }
        assertEquals(0, info.symlinks)
        assertEquals(1, info.dereferenced)

        // The backup must be portable even if the persistent l2s store is gone.
        assertTrue(target.delete())
        val restoredRoot = File(parent, "restored-persistent-l2s")
        DataBackup.restore(zipFile, restoredRoot)
        val restoredFile = File(restoredRoot, "dsh/sessions/project/session-1/session.v4.jsonl.zstd")
        assertTrue(restoredFile.isFile)
        assertFalse(Files.isSymbolicLink(restoredFile.toPath()))
        assertEquals("persistent session bytes", restoredFile.readText())
    }

    @Test
    fun encryptedBackupRoundTripsAndRejectsAWrongPassword() {
        val root = File(parent, "userdata-encrypted")
        val dsh = File(root, "dsh").apply { mkdirs() }
        File(root, "workspace").mkdirs()
        File(dsh, "config.json").writeText("{\"login\":\"kept\"}")
        File(root, "workspace/note.txt").writeText("encrypted workspace data")

        val password = "correct horse battery"
        val encrypted = File(parent, "backup-${UUID.randomUUID()}.dshenc")
        encrypted.outputStream().use { raw ->
            BackupCrypto.encryptingStream(raw, password.toCharArray()).use { cipherOut ->
                DataBackup.export(context, cipherOut, root)
            }
        }
        assertTrue(BackupCrypto.isEncrypted(encrypted))

        val decrypted = File(parent, "decrypted.zip")
        BackupCrypto.decryptFile(encrypted, decrypted, password.toCharArray())
        val restoredRoot = File(parent, "restored-encrypted-userdata")
        val restored = DataBackup.restore(decrypted, restoredRoot)
        assertEquals(2, restored.entries)
        assertEquals("{\"login\":\"kept\"}", File(restoredRoot, "dsh/config.json").readText())
        assertEquals("encrypted workspace data", File(restoredRoot, "workspace/note.txt").readText())

        var wrongRejected = false
        try {
            BackupCrypto.decryptFile(encrypted, File(parent, "decrypted-wrong.zip"), "wrong password".toCharArray())
        } catch (_: BackupCrypto.BackupPasswordException) {
            wrongRejected = true
        }
        assertTrue(wrongRejected)
    }

    @Test
    fun selectiveRestoreKeepsUnselectedUserData() {
        val backupRoot = File(parent, "selective-backup-source")
        val backupDsh = File(backupRoot, "dsh").apply { mkdirs() }
        File(backupDsh, ".credentials.yaml").writeText("backup credentials")
        File(backupDsh, "profiles/web").apply { mkdirs() }
        File(backupDsh, "profiles/web/cordis.patch.yml").writeText("backup profile")
        File(backupDsh, "sessions").apply { mkdirs() }
        File(backupDsh, "sessions/backup-session.txt").writeText("backup session")
        File(backupRoot, "workspace").apply { mkdirs() }
        File(backupRoot, "workspace/backup-workspace.txt").writeText("backup workspace")
        val zipFile = File(parent, "selective-backup.zip")
        zipFile.outputStream().use { DataBackup.export(context, it, backupRoot) }

        val liveRoot = File(parent, "selective-live")
        val liveDsh = File(liveRoot, "dsh").apply { mkdirs() }
        File(liveDsh, ".credentials.yaml").writeText("current credentials")
        File(liveDsh, "profiles/web").apply { mkdirs() }
        File(liveDsh, "profiles/web/cordis.patch.yml").writeText("current profile")
        File(liveDsh, "sessions").apply { mkdirs() }
        File(liveDsh, "sessions/current-session.txt").writeText("current session")
        File(liveDsh, "unrelated.txt").writeText("current unrelated")
        File(liveRoot, "workspace").apply { mkdirs() }
        File(liveRoot, "workspace/current-workspace.txt").writeText("current workspace")

        val settingsRestore = DataBackup.restoreScoped(
            zipFile, liveRoot, DataBackup.RestoreScope.SETTINGS_LOGIN,
        )
        assertEquals(2, settingsRestore.entries)
        assertEquals("backup credentials", File(liveRoot, "dsh/.credentials.yaml").readText())
        assertEquals("backup profile", File(liveRoot, "dsh/profiles/web/cordis.patch.yml").readText())
        assertEquals("current session", File(liveRoot, "dsh/sessions/current-session.txt").readText())
        assertEquals("current unrelated", File(liveRoot, "dsh/unrelated.txt").readText())
        assertEquals("current workspace", File(liveRoot, "workspace/current-workspace.txt").readText())
        assertFalse(File(liveRoot, "dsh/sessions/backup-session.txt").exists())
        assertFalse(File(liveRoot, "workspace/backup-workspace.txt").exists())

        DataBackup.restoreScoped(zipFile, liveRoot, DataBackup.RestoreScope.WORKSPACE)
        assertEquals("backup workspace", File(liveRoot, "workspace/backup-workspace.txt").readText())
        assertFalse(File(liveRoot, "workspace/current-workspace.txt").exists())
        assertEquals("backup credentials", File(liveRoot, "dsh/.credentials.yaml").readText())
        assertEquals("current session", File(liveRoot, "dsh/sessions/current-session.txt").readText())
    }
}
