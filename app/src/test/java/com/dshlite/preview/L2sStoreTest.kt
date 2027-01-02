package com.dshlite.preview

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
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
    fun copiesLegacyFilesIntoUserdataAndRemovesTheLegacyDirectory() {
        val rootfs = File(parent, "rootfs")
        val oldStore = File(rootfs, "root/.l2s/sub").apply { mkdirs() }
        File(oldStore, "session").writeText("session bytes")
        File(oldStore, "attachment").writeText("attachment bytes")
        val userDataRoot = File(parent, "userdata").apply { mkdirs() }

        val result = L2sStore.migrateLegacy(rootfs, userDataRoot)

        assertTrue(result.migrated)
        assertEquals(2, result.copiedFiles)
        assertTrue(result.legacyRemoved)
        val newStore = File(userDataRoot, "l2s")
        assertEquals("session bytes", File(newStore, "sub/session").readText())
        assertEquals("attachment bytes", File(newStore, "sub/attachment").readText())
        assertFalse(File(rootfs, "root/.l2s").exists())
    }

    @Test
    fun mergesIntoAnExistingStoreAndSecondRunIsANoOp() {
        val rootfs = File(parent, "rootfs")
        val legacy = File(rootfs, "root/.l2s").apply { mkdirs() }
        File(legacy, "from-legacy").writeText("legacy")
        val userDataRoot = File(parent, "userdata").apply { mkdirs() }
        val persistent = File(userDataRoot, "l2s").apply { mkdirs() }
        File(persistent, "new-entry").writeText("new")

        val first = L2sStore.migrateLegacy(rootfs, userDataRoot)
        assertTrue(first.migrated)
        assertEquals(1, first.copiedFiles)
        assertEquals("legacy", File(persistent, "from-legacy").readText())
        assertEquals("new", File(persistent, "new-entry").readText())

        val second = L2sStore.migrateLegacy(rootfs, userDataRoot)
        assertFalse(second.migrated)
        assertEquals("legacy", File(persistent, "from-legacy").readText())
    }

    @Test
    fun emptyLegacyStoreDoesNotCreateOrChangeUserdata() {
        val rootfs = File(parent, "rootfs")
        File(rootfs, "root/.l2s").apply { mkdirs() }
        val userDataRoot = File(parent, "userdata").apply { mkdirs() }

        val result = L2sStore.migrateLegacy(rootfs, userDataRoot)

        assertFalse(result.migrated)
        assertTrue(File(rootfs, "root/.l2s").isDirectory)
        assertFalse(File(userDataRoot, "l2s").exists())
    }

    @Test
    fun conflictingExistingFileAbortsBeforeDeletingTheLegacyStore() {
        val rootfs = File(parent, "rootfs")
        val legacy = File(rootfs, "root/.l2s").apply { mkdirs() }
        val source = File(legacy, "same-name").apply { writeText("legacy-bytes") }
        val userDataRoot = File(parent, "userdata").apply { mkdirs() }
        val existing = File(userDataRoot, "l2s/same-name").apply {
            parentFile?.mkdirs()
            writeText("new-store-bytes")
        }

        var failed = false
        try {
            L2sStore.migrateLegacy(rootfs, userDataRoot)
        } catch (_: IllegalStateException) {
            failed = true
        }

        assertTrue(failed)
        assertTrue(source.isFile)
        assertEquals("new-store-bytes", existing.readText())
    }
}
