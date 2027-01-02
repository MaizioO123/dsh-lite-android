package com.dshlite.preview

import android.content.Context
import android.system.Os
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class L2sStoreInstrumentedTest {
    private lateinit var parent: File
    private lateinit var rootfs: File
    private lateinit var userDataRoot: File

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        parent = File(context.cacheDir, "l2s-store-test-${UUID.randomUUID()}").apply { mkdirs() }
        rootfs = File(parent, "rootfs").apply { mkdirs() }
        userDataRoot = File(parent, "userdata").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        runCatching { parent.deleteRecursively() }
    }

    @Test
    fun materializesLinksFromThe0130UserdataStoreAndKeepsOrdinarySymlinks() {
        val store = File(userDataRoot, "l2s").apply { mkdirs() }
        val finalFile = File(store, ".l2s.session.v4.jsonl.zstd.a4b4c609b5f3.tmp0001.0001")
            .apply { writeText("session bytes") }
        val intermediate = File(store, ".l2s.session.v4.jsonl.zstd.a4b4c609b5f3.tmp0001")
        Files.createSymbolicLink(intermediate.toPath(), finalFile.toPath())

        val sessionDir = File(userDataRoot, "dsh/sessions/project/session-1").apply { mkdirs() }
        val sessionLink = File(sessionDir, "session.v4.jsonl.zstd")
        Files.createSymbolicLink(sessionLink.toPath(), intermediate.toPath())

        val runtimeBin = File(rootfs, "opt/dsh").apply { mkdirs() }
        val runtimeLink = File(runtimeBin, "runtime-link")
        Files.createSymbolicLink(runtimeLink.toPath(), intermediate.toPath())

        val workspace = File(userDataRoot, "workspace").apply { mkdirs() }
        File(workspace, "note.txt").writeText("workspace note")
        val workspaceLink = File(workspace, "note-link.txt")
        Files.createSymbolicLink(workspaceLink.toPath(), File("note.txt").toPath())

        val result = L2sStore.materializeLegacy(rootfs, userDataRoot)

        assertTrue(result.migrated)
        assertEquals(2, result.materializedLinks)
        assertEquals(1, result.removedStores)
        assertEquals(0, result.remainingLiveLinks)
        assertFalse(Files.isSymbolicLink(sessionLink.toPath()))
        assertTrue(Files.isRegularFile(sessionLink.toPath()))
        assertEquals("session bytes", sessionLink.readText())
        assertFalse(Files.isSymbolicLink(runtimeLink.toPath()))
        assertTrue(Files.isRegularFile(runtimeLink.toPath()))
        assertEquals("session bytes", runtimeLink.readText())
        assertEquals("note.txt", Files.readSymbolicLink(workspaceLink.toPath()).toString())
        assertFalse(store.exists())

        val second = L2sStore.materializeLegacy(rootfs, userDataRoot)
        assertFalse(second.migrated)
        assertEquals("session bytes", sessionLink.readText())
        assertEquals("session bytes", runtimeLink.readText())
    }

    @Test
    fun unreadableRuntimeBindPlaceholderDoesNotBlockMaterialization() {
        val legacyStore = File(rootfs, "root/.l2s").apply { mkdirs() }
        val finalFile = File(legacyStore, ".l2s.session.v4.jsonl.zstd.1234.tmp0001.0001")
            .apply { writeText("session bytes") }
        val intermediate = File(legacyStore, ".l2s.session.v4.jsonl.zstd.1234.tmp0001")
        Files.createSymbolicLink(intermediate.toPath(), finalFile.toPath())
        val sessionDir = File(userDataRoot, "dsh/sessions/project/session-1").apply { mkdirs() }
        val sessionLink = File(sessionDir, "session.v4.jsonl.zstd")
        Files.createSymbolicLink(sessionLink.toPath(), intermediate.toPath())

        // PRoot can leave bind placeholders such as rootfs/system with mode 000.
        val placeholder = File(rootfs, "system").apply { mkdirs() }
        Os.chmod(placeholder.absolutePath, 0)
        try {
            val result = L2sStore.materializeLegacy(rootfs, userDataRoot)
            assertTrue(result.migrated)
            assertEquals(1, result.materializedLinks)
            assertEquals(1, result.removedStores)
            assertFalse(Files.isSymbolicLink(sessionLink.toPath()))
            assertEquals("session bytes", sessionLink.readText())
            assertFalse(File(rootfs, "root/.l2s").exists())
        } finally {
            runCatching { Os.chmod(placeholder.absolutePath, 0x1C0) }
        }
    }
}
