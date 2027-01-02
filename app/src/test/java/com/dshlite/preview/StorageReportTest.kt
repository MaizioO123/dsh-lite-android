package com.dshlite.preview

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class StorageReportTest {
    private lateinit var parent: File
    private lateinit var files: File
    private lateinit var cache: File
    private lateinit var webview: File

    @Before
    fun setUp() {
        parent = Files.createTempDirectory("storage-report-test-").toFile()
        files = File(parent, "files").apply { mkdirs() }
        cache = File(parent, "cache").apply { mkdirs() }
        webview = File(parent, "app_webview").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        runCatching { parent.deleteRecursively() }
    }

    @Test
    fun reportsKnownPathsWithoutCountingTheActiveManifestAsLeftover() {
        write(File(files, "runtime/rootfs/usr/bin/tool"), 1000)
        write(File(files, "runtime/rootfs/root/.dsh/session"), 500)
        write(File(files, "runtime/rootfs.old/old-file"), 200)
        write(File(files, "runtime/rootfs.tmp/staged"), 300)
        write(File(files, "runtime/active-manifest.json"), 50)
        write(File(files, "userdata/dsh/storages/workspace.json"), 111)
        write(File(files, "userdata/workspace/Inbox/a.txt"), 222)
        write(File(files, "userdata/workspace/projects/p1/file.txt"), 333)
        write(File(files, "userdata/l2s/legacy-entry"), 444)
        write(File(files, "logs/dsh.log"), 555)
        write(File(cache, "proot-tmp/t"), 666)
        write(File(webview, "Default/x"), 777)

        val report = StorageReport.scan(files, cache, webview)

        assertEquals(1500, report.rootfs)
        assertEquals(500, report.runtimeLeftovers)
        assertEquals(listOf("rootfs.old", "rootfs.tmp"), report.leftoverNames)
        assertEquals(111, report.dsh)
        assertEquals(222 + 333, report.workspace)
        assertEquals(333, report.projects)
        assertEquals(444, report.legacyL2s)
        assertTrue(report.legacyL2sPresent)
        assertEquals(555, report.logs)
        assertEquals(666, report.cache)
        assertEquals(777, report.webView)
        assertTrue(report.webViewPresent)
        assertEquals(0, report.unreadable)
        assertEquals(0, report.symlinksSkipped)
    }

    @Test
    fun missingPathsReportZero() {
        val report = StorageReport.scan(files, cache, null)
        assertEquals(0, report.rootfs)
        assertEquals(0, report.runtimeLeftovers)
        assertTrue(report.leftoverNames.isEmpty())
        assertEquals(0, report.dsh)
        assertEquals(0, report.workspace)
        assertEquals(0, report.projects)
        assertEquals(0, report.legacyL2s)
        assertFalse(report.legacyL2sPresent)
        assertEquals(0, report.logs)
        assertEquals(0, report.cache)
        assertEquals(0, report.webView)
        assertFalse(report.webViewPresent)
    }

    @Test
    fun symlinksAreNotFollowed() {
        val target = File(parent, "outside.bin").apply { writeBytes(ByteArray(100_000)) }
        val link = File(files, "userdata/workspace/link.bin")
        link.parentFile?.mkdirs()
        val created = try {
            Files.createSymbolicLink(link.toPath(), target.toPath())
            true
        } catch (_: Exception) {
            false
        }
        if (!created) return
        write(File(files, "userdata/workspace/real.txt"), 12)

        val report = StorageReport.scan(files, cache, null)

        assertEquals(12, report.workspace)
        assertEquals(1, report.symlinksSkipped)
    }

    @Test
    fun formatsByteCounts() {
        assertEquals("0 B", StorageReport.formatBytes(0))
        assertEquals("1023 B", StorageReport.formatBytes(1023))
        assertEquals("1.0 KB", StorageReport.formatBytes(1024))
        assertEquals("1.5 KB", StorageReport.formatBytes(1536))
        assertEquals("1.0 MB", StorageReport.formatBytes(1024L * 1024))
        assertEquals("1.2 GB", StorageReport.formatBytes((1.2 * 1024 * 1024 * 1024).toLong()))
    }

    private fun write(file: File, size: Int) {
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(size))
    }
}
