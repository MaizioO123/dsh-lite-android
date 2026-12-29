package com.dshlite.preview

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RuntimeL2sTest {
    private lateinit var parent: File

    @Before
    fun setUp() {
        parent = Files.createTempDirectory("runtime-l2s-test-").toFile()
    }

    @After
    fun tearDown() {
        runCatching { parent.deleteRecursively() }
    }

    @Test
    fun copiesLinkStoreIntoNewRootfsAndLeavesOldRootfsForRollback() {
        val oldRootfs = File(parent, "old-rootfs").apply { mkdirs() }
        val oldStore = File(oldRootfs, RuntimeL2s.GUEST_PATH).apply { mkdirs() }
        File(oldStore, ".l2s.session.v4.jsonl.zstd.29a1dcf76545.tmp0001").writeText("session bytes")
        val newRootfs = File(parent, "new-rootfs")
        File(newRootfs, "root").apply { mkdirs() }

        assertEquals(1, RuntimeL2s.preserve(oldRootfs, newRootfs))

        assertEquals(
            "session bytes",
            File(newRootfs, "root/.l2s/.l2s.session.v4.jsonl.zstd.29a1dcf76545.tmp0001").readText(),
        )
        assertTrue(
            File(oldRootfs, "root/.l2s/.l2s.session.v4.jsonl.zstd.29a1dcf76545.tmp0001").isFile,
        )
    }

    @Test
    fun replacesStaleArchiveStoreAndCopiesNestedDirectories() {
        val oldRootfs = File(parent, "old-rootfs")
        File(oldRootfs, "root/.l2s/sub").apply { mkdirs() }
        File(oldRootfs, "root/.l2s/sub/attachment").writeText("attachment bytes")
        val newRootfs = File(parent, "new-rootfs")
        File(newRootfs, "root/.l2s/sub").apply { mkdirs() }
        File(newRootfs, "root/.l2s/sub/stale").writeText("stale")

        assertEquals(1, RuntimeL2s.preserve(oldRootfs, newRootfs))

        assertFalse(File(newRootfs, "root/.l2s/sub/stale").exists())
        assertEquals("attachment bytes", File(newRootfs, "root/.l2s/sub/attachment").readText())
    }

    @Test
    fun missingOldStoreLeavesStagedStoreAlone() {
        val oldRootfs = File(parent, "old-rootfs").apply { mkdirs() }
        val newRootfs = File(parent, "new-rootfs")
        File(newRootfs, "root/.l2s").apply { mkdirs() }
        File(newRootfs, "root/.l2s/from-archive").writeText("keep")

        assertEquals(0, RuntimeL2s.preserve(oldRootfs, newRootfs))

        assertEquals("keep", File(newRootfs, "root/.l2s/from-archive").readText())
    }
}
