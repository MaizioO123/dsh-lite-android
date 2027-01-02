package com.dshlite.preview

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class L2sStoreTest {
    private lateinit var parent: File

    @Before
    fun setUp() {
        parent = Files.createTempDirectory("l2s-store-test-").toFile()
    }

    @After
    fun tearDown() {
        runCatching { parent.deleteRecursively() }
    }

    @Test
    fun missingLegacyStoresAreANoOpAndDoNotCreateAUserdataStore() {
        val rootfs = File(parent, "rootfs").apply { mkdirs() }
        val userDataRoot = File(parent, "userdata").apply { mkdirs() }

        val result = L2sStore.materializeLegacy(rootfs, userDataRoot)

        assertFalse(result.migrated)
        assertEquals(0, result.materializedLinks)
        assertFalse(File(userDataRoot, "l2s").exists())
        assertFalse(File(rootfs, "root/.l2s").exists())
    }

    @Test
    fun emptyLegacyPlaceholderIsRemovedWithoutCreatingAUserdataStore() {
        val rootfs = File(parent, "rootfs").apply { mkdirs() }
        File(rootfs, "root/.l2s").apply { mkdirs() }
        val userDataRoot = File(parent, "userdata").apply { mkdirs() }

        val result = L2sStore.materializeLegacy(rootfs, userDataRoot)

        assertTrue(result.migrated)
        assertEquals(1, result.removedStores)
        assertEquals(0, result.materializedLinks)
        assertFalse(File(rootfs, "root/.l2s").exists())
        assertFalse(File(userDataRoot, "l2s").exists())
    }

    @Test
    fun materializesLegacyUserdataStoreLinksAndRemovesTheStore() {
        assumeSymlinks()
        val rootfs = File(parent, "rootfs").apply { mkdirs() }
        val userDataRoot = File(parent, "userdata").apply { mkdirs() }
        val store = File(userDataRoot, "l2s").apply { mkdirs() }
        val finalFile = File(store, ".l2s.session.v4.jsonl.zstd.29a1dcf76545.tmp0001.0001")
            .apply {
                writeText("session bytes")
                setExecutable(true, false)
            }
        val intermediate = File(store, ".l2s.session.v4.jsonl.zstd.29a1dcf76545.tmp0001")
        Files.createSymbolicLink(intermediate.toPath(), finalFile.toPath())

        val sessionDir = File(userDataRoot, "dsh/sessions/project/session-1").apply { mkdirs() }
        val sessionLink = File(sessionDir, "session.v4.jsonl.zstd")
        Files.createSymbolicLink(sessionLink.toPath(), intermediate.toPath())
        val runtimeDir = File(rootfs, "opt/dsh").apply { mkdirs() }
        val runtimeLink = File(runtimeDir, "native-module.node")
        Files.createSymbolicLink(runtimeLink.toPath(), intermediate.toPath())

        val workspace = File(userDataRoot, "workspace").apply { mkdirs() }
        File(workspace, "note.txt").writeText("workspace note")
        val ordinaryLink = File(workspace, "note-link.txt")
        Files.createSymbolicLink(ordinaryLink.toPath(), File("note.txt").toPath())

        val result = L2sStore.materializeLegacy(rootfs, userDataRoot)

        assertTrue(result.migrated)
        assertEquals(2, result.materializedLinks)
        assertEquals(1, result.removedStores)
        assertEquals(0, result.skippedLinks)
        assertEquals(0, result.remainingLiveLinks)
        assertFalse(Files.isSymbolicLink(sessionLink.toPath()))
        assertTrue(sessionLink.isFile)
        assertEquals("session bytes", sessionLink.readText())
        assertTrue(sessionLink.canExecute())
        assertFalse(Files.isSymbolicLink(runtimeLink.toPath()))
        assertEquals("session bytes", runtimeLink.readText())
        assertEquals("note.txt", Files.readSymbolicLink(ordinaryLink.toPath()).toString())
        assertEquals("workspace note", ordinaryLink.readText())
        assertFalse(store.exists())

        val second = L2sStore.materializeLegacy(rootfs, userDataRoot)
        assertFalse(second.migrated)
        assertEquals("session bytes", sessionLink.readText())
        assertEquals("session bytes", runtimeLink.readText())
    }

    @Test
    fun materializesTheOldRootfsStoreAndUserdataReferences() {
        assumeSymlinks()
        val rootfs = File(parent, "rootfs").apply { mkdirs() }
        val userDataRoot = File(parent, "userdata").apply { mkdirs() }
        val store = File(rootfs, "root/.l2s").apply { mkdirs() }
        val finalFile = File(store, ".l2s.attachment.9f2a.tmp0001.0001")
            .apply { writeText("attachment bytes") }
        val intermediate = File(store, ".l2s.attachment.9f2a.tmp0001")
        Files.createSymbolicLink(intermediate.toPath(), finalFile.toPath())

        val attachDir = File(userDataRoot, "dsh/attachments/v1/objects/9f").apply { mkdirs() }
        val userLink = File(attachDir, "9f2a")
        Files.createSymbolicLink(userLink.toPath(), intermediate.toPath())
        val runtimeLink = File(rootfs, "usr/lib/blob").apply {
            parentFile?.mkdirs()
        }
        Files.createSymbolicLink(runtimeLink.toPath(), intermediate.toPath())

        val result = L2sStore.materializeLegacy(rootfs, userDataRoot)

        assertTrue(result.migrated)
        assertEquals(2, result.materializedLinks)
        assertEquals(1, result.removedStores)
        assertFalse(Files.isSymbolicLink(userLink.toPath()))
        assertFalse(Files.isSymbolicLink(runtimeLink.toPath()))
        assertEquals("attachment bytes", userLink.readText())
        assertEquals("attachment bytes", runtimeLink.readText())
        assertFalse(File(rootfs, "root/.l2s").exists())
    }

    @Test
    fun keepsTheStoreWhenALiveUserdataLinkCannotBeMaterialized() {
        assumeSymlinks()
        val rootfs = File(parent, "rootfs").apply { mkdirs() }
        val userDataRoot = File(parent, "userdata").apply {
            mkdirs()
        }
        val store = File(userDataRoot, "l2s").apply { mkdirs() }
        val directoryTarget = File(store, "directory-target").apply { mkdirs() }
        File(directoryTarget, "bytes").writeText("directory bytes")
        val userLink = File(userDataRoot, "dsh/directory-link")
        userLink.parentFile?.mkdirs()
        Files.createSymbolicLink(userLink.toPath(), directoryTarget.toPath())

        var failed = false
        try {
            L2sStore.materializeLegacy(rootfs, userDataRoot)
        } catch (_: IllegalStateException) {
            failed = true
        }

        assertTrue(failed)
        assertTrue(store.isDirectory)
        assertTrue(Files.isSymbolicLink(userLink.toPath()))
    }

    private fun assumeSymlinks() {
        val dir = File(parent, "symlink-probe").apply { mkdirs() }
        val target = File(dir, "target").apply { writeText("x") }
        val link = File(dir, "link")
        val ok = try {
            Files.createSymbolicLink(link.toPath(), target.toPath())
            true
        } catch (_: IOException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        }
        assumeTrue("symbolic links are not available on this host", ok)
    }
}
