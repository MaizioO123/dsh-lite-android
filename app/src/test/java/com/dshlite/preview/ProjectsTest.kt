package com.dshlite.preview

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProjectsTest {
    private lateinit var parent: File
    private lateinit var workspaceDir: File
    private lateinit var dshDir: File

    @Before
    fun setUp() {
        parent = Files.createTempDirectory("projects-test-").toFile()
        workspaceDir = File(parent, "workspace").apply { mkdirs() }
        dshDir = File(parent, "dsh").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        runCatching { parent.deleteRecursively() }
    }

    @Test
    fun validatesProjectNames() {
        assertNull(Projects.validateName("项目 一"))
        assertNull(Projects.validateName("a.b"))
        assertNull(Projects.validateName("  padded  "))
        for (bad in listOf(
            "",
            "   ",
            ".",
            "..",
            "a/b",
            "a\\b",
            "a\u0001b",
            ".l2s.session.v4.jsonl.zstd",
            "x".repeat(81),
        )) {
            assertNotNull("expected invalid: $bad", Projects.validateName(bad))
        }
    }

    @Test
    fun createsListsAndRenamesUnregisteredProjectsUnderTheWorkspaceBind() {
        val info = Projects.create(workspaceDir, dshDir, "  项目 一  ")
        assertEquals("项目 一", info.name)
        assertEquals("/root/workspace/projects/项目 一", info.guestPath)
        assertFalse(info.registered)
        assertTrue(File(workspaceDir, "projects/项目 一").isDirectory)
        assertTrue(Projects.registry(dshDir) is Projects.Registry.Missing)

        Projects.create(workspaceDir, dshDir, "alpha")
        assertThrows(IllegalArgumentException::class.java) {
            Projects.create(workspaceDir, dshDir, "ALPHA")
        }
        assertEquals(
            listOf("alpha", "项目 一"),
            Projects.list(workspaceDir, dshDir).map { it.name }.sorted(),
        )

        val renamed = Projects.rename(workspaceDir, dshDir, "alpha", "beta")
        assertEquals("beta", renamed.name)
        assertTrue(File(workspaceDir, "projects/beta").isDirectory)
        assertFalse(File(workspaceDir, "projects/alpha").exists())
        assertEquals(
            listOf("beta", "项目 一"),
            Projects.list(workspaceDir, dshDir).map { it.name }.sorted(),
        )

        assertThrows(IllegalArgumentException::class.java) {
            Projects.rename(workspaceDir, dshDir, "beta", "项目 一")
        }
        assertTrue(File(workspaceDir, "projects/beta").isDirectory)
        assertThrows(IllegalArgumentException::class.java) {
            Projects.create(workspaceDir, dshDir, "bad/name")
        }
    }

    @Test
    fun registeredProjectIsShownWithItsTitleAndCannotBeRenamed() {
        File(workspaceDir, "projects/foo").mkdirs()
        writeRegistry(
            path = "/root/workspace/projects/foo",
            title = "Foo Project",
        )

        val info = Projects.list(workspaceDir, dshDir).single()
        assertEquals("foo", info.name)
        assertTrue(info.registered)
        assertEquals("Foo Project", info.workspaceTitle)

        val error = assertThrows(IllegalStateException::class.java) {
            Projects.rename(workspaceDir, dshDir, "foo", "bar")
        }
        assertTrue(error.message!!.contains("官方 UI"))
        assertTrue(File(workspaceDir, "projects/foo").isDirectory)
        assertFalse(File(workspaceDir, "projects/bar").exists())
    }

    @Test
    fun unreadableRegistryBlocksPhysicalRenameButStillLists() {
        File(workspaceDir, "projects/foo").mkdirs()
        File(dshDir, "storages").mkdirs()
        File(dshDir, "storages/workspace.json").writeText("{broken")

        assertTrue(Projects.registry(dshDir) is Projects.Registry.Unreadable)
        val info = Projects.list(workspaceDir, dshDir).single()
        assertEquals("foo", info.name)
        assertFalse(info.registered)

        val error = assertThrows(IllegalStateException::class.java) {
            Projects.rename(workspaceDir, dshDir, "foo", "bar")
        }
        assertTrue(error.message!!.contains("workspace.json"))
        assertTrue(File(workspaceDir, "projects/foo").isDirectory)
        assertFalse(File(workspaceDir, "projects/bar").exists())
    }

    @Test
    fun aSymlinkedDirectoryIsNotListedOrRenamed() {
        File(workspaceDir, "projects").mkdirs()
        val target = File(parent, "outside").apply { mkdirs() }
        val link = File(workspaceDir, "projects/linked")
        val created = try {
            Files.createSymbolicLink(link.toPath(), target.toPath())
            true
        } catch (_: Exception) {
            false
        }
        if (!created) return
        assertTrue(Projects.list(workspaceDir, dshDir).isEmpty())
        assertThrows(IllegalStateException::class.java) {
            Projects.rename(workspaceDir, dshDir, "linked", "other")
        }
    }

    private fun writeRegistry(path: String, title: String) {
        File(dshDir, "storages").mkdirs()
        File(dshDir, "storages/workspace.json").writeText(
            """
            {
              "global": {"workspaceIds": ["ws1"], "archivedSessionIds": []},
              "tables": {
                "workspaces": {
                  "ws1": {
                    "title": "$title",
                    "defaultEnvironmentId": "env1",
                    "sessionIds": []
                  }
                },
                "environments": {
                  "env1": {
                    "resources": [{"kind": "dir", "path": "$path"}]
                  }
                }
              }
            }
            """.trimIndent()
        )
    }
}
