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
}
