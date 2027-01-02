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
    fun migrationRewritesUserAndRuntimeLinksAndCopiesTheStoreChain() {
        val legacyStore = File(rootfs, "root/.l2s").apply { mkdirs() }
        val finalFile = File(legacyStore, ".l2s.session.v4.jsonl.zstd.a4b4c609b5f3.0001")
            .apply { writeText("session bytes") }
        val intermediate = File(legacyStore, ".l2s.session.v4.jsonl.zstd.a4b4c609b5f3.tmp0001")
        Files.createSymbolicLink(intermediate.toPath(), finalFile.toPath())

        val sessionDir = File(userDataRoot, "dsh/sessions/project/session-1").apply { mkdirs() }
        val sessionLink = File(sessionDir, "session.v4.jsonl.zstd")
        Files.createSymbolicLink(sessionLink.toPath(), intermediate.toPath())

        val workspace = File(userDataRoot, "workspace").apply { mkdirs() }
        File(workspace, "note.txt").writeText("workspace note")
        val workspaceLink = File(workspace, "note-link.txt")
        Files.createSymbolicLink(workspaceLink.toPath(), File("note.txt").toPath())

        val runtimeBin = File(rootfs, "opt/dsh").apply { mkdirs() }
        val runtimeLink = File(runtimeBin, "runtime-link")
        Files.createSymbolicLink(runtimeLink.toPath(), intermediate.toPath())

        val result = L2sStore.migrateLegacy(rootfs, userDataRoot)

        assertTrue(result.migrated)
        assertEquals(1, result.copiedFiles)
        assertEquals(3, result.rewrittenLinks)
        assertTrue(result.legacyRemoved)
        val newStore = File(userDataRoot, "l2s")
        assertEquals("session bytes", File(newStore, finalFile.name).readText())
        assertEquals("session bytes", sessionLink.readText())
        assertEquals("session bytes", runtimeLink.readText())
        assertEquals("session bytes", newStore.resolve(intermediate.name).readText())
        assertTrue(Files.readSymbolicLink(sessionLink.toPath()).toString().startsWith(newStore.absolutePath))
        assertTrue(Files.readSymbolicLink(runtimeLink.toPath()).toString().startsWith(newStore.absolutePath))
        assertEquals("note.txt", Files.readSymbolicLink(workspaceLink.toPath()).toString())
        assertFalse(File(rootfs, "root/.l2s").exists())

        val second = L2sStore.migrateLegacy(rootfs, userDataRoot)
        assertFalse(second.migrated)
        assertEquals("session bytes", sessionLink.readText())
    }

    @Test
    fun unreadableRuntimeBindPlaceholderDoesNotBlockMigration() {
        val legacyStore = File(rootfs, "root/.l2s").apply { mkdirs() }
        val finalFile = File(legacyStore, ".l2s.session.v4.jsonl.zstd.1234.0001")
            .apply { writeText("session bytes") }
        val sessionDir = File(userDataRoot, "dsh/sessions/project/session-1").apply { mkdirs() }
        val sessionLink = File(sessionDir, "session.v4.jsonl.zstd")
        Files.createSymbolicLink(sessionLink.toPath(), finalFile.toPath())

        // PRoot can leave bind placeholders such as rootfs/system with mode 000.
        val placeholder = File(rootfs, "system").apply { mkdirs() }
        Os.chmod(placeholder.absolutePath, 0)
        try {
            val result = L2sStore.migrateLegacy(rootfs, userDataRoot)
            assertTrue(result.migrated)
            assertEquals("session bytes", sessionLink.readText())
            assertEquals("session bytes", File(userDataRoot, "l2s/${finalFile.name}").readText())
        } finally {
            runCatching { Os.chmod(placeholder.absolutePath, 0x1C0) }
        }
    }
}
