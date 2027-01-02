package com.dshlite.preview

import com.github.luben.zstd.Zstd
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WorkspaceRepairTest {
    private lateinit var dsh: File
    private lateinit var workspaceFile: File
    private lateinit var originalWorkspace: ByteArray

    @Before
    fun setUp() {
        dsh = Files.createTempDirectory("workspace-repair-test-").toFile()
        File(dsh, "storages").mkdirs()
        workspaceFile = File(dsh, "storages/workspace.json")
        originalWorkspace = workspaceJson().toByteArray(Charsets.UTF_8)
        workspaceFile.writeBytes(originalWorkspace)
    }

    @After
    fun tearDown() {
        runCatching { dsh.deleteRecursively() }
    }

    @Test
    fun plansOnlyUngroupedNonBlankSessionsAndReportsEverySkipReason() {
        writeSession("session-valid", "/root/workspace", lines = 2)
        writeSession("session-zstd", "/root/workspace/projects/demo", lines = 3, zstd = true)
        writeSession("session-blank", "/root/workspace", lines = 1)
        writeSession("session-archived", "/root/workspace", lines = 2)
        writeSession("session-grouped", "/root/workspace", lines = 2)
        writeSession("session-no-log", "/root/workspace", lines = 2, noLog = true)
        writeSession("session-elsewhere", "/root/other", lines = 2)
        writeSession("session-broken", "/root/workspace", lines = 2, raw = "{not json\n{}\n")
        writeSession(
            "session-corrupt-zstd",
            "/root/workspace",
            lines = 2,
            zstd = true,
            rawBytes = "not zstd".toByteArray(),
        )

        val plan = WorkspaceRepair.plan(dsh)

        assertEquals(
            listOf(
                WorkspaceRepair.Match("session-valid", "ws-default", "workspace", "/root/workspace"),
                WorkspaceRepair.Match(
                    "session-zstd",
                    "ws-second",
                    "Second Project",
                    "/root/workspace/projects/demo",
                ),
            ),
            plan.matches,
        )
        val counts = plan.skipCounts()
        assertEquals(1, counts[WorkspaceRepair.SkipReason.ARCHIVED])
        assertEquals(1, counts[WorkspaceRepair.SkipReason.ALREADY_GROUPED])
        assertEquals(1, counts[WorkspaceRepair.SkipReason.BLANK])
        assertEquals(1, counts[WorkspaceRepair.SkipReason.NO_SESSION_LOG])
        assertEquals(1, counts[WorkspaceRepair.SkipReason.NO_MATCHING_WORKSPACE])
        assertEquals(1, counts[WorkspaceRepair.SkipReason.INVALID_HEADER])
        assertEquals(1, counts[WorkspaceRepair.SkipReason.READ_ERROR])
        assertEquals(7, plan.skipped.size)
        // Planning is read-only.
        assertTrue(originalWorkspace.contentEquals(workspaceFile.readBytes()))
        assertFalse(hasFileNamed("workspace.json.bak-"))
        assertFalse(hasFileNamed("workspace.json.tmp-"))
    }

    @Test
    fun applyWritesMembershipBackupAndPreservesEverythingElse() {
        writeSession("session-b", "/root/workspace", lines = 2)
        writeSession("session-a", "/root/workspace", lines = 2)
        val beforePlan = WorkspaceRepair.plan(dsh)
        assertEquals(listOf("session-a", "session-b"), beforePlan.matches.map { it.sessionId })

        val applied = WorkspaceRepair.apply(beforePlan)

        assertEquals(2, applied.applied.size)
        assertTrue(applied.backup.isFile)
        assertTrue(originalWorkspace.contentEquals(applied.backup.readBytes()))
        assertFalse(originalWorkspace.contentEquals(workspaceFile.readBytes()))
        assertTrue(applied.backup.name.startsWith("workspace.json.bak-"))

        val doc = JSONObject(String(workspaceFile.readBytes(), Charsets.UTF_8))
        val ws = doc.getJSONObject("tables").getJSONObject("workspaces").getJSONObject("ws-default")
        val ids = ws.getJSONArray("sessionIds")
        // Matches the JS tool's unshift order.
        assertEquals("session-b", ids.getString(0))
        assertEquals("session-a", ids.getString(1))
        assertEquals("session-grouped", ids.getString(2))
        assertFalse("2027-01-02T00:00:00.000Z" == ws.getString("updatedAt"))
        java.time.Instant.parse(ws.getString("updatedAt"))
        assertEquals(
            listOf("session-archived"),
            doc.getJSONObject("global").getJSONArray("archivedSessionIds").let { array ->
                (0 until array.length()).map { array.getString(it) }
            },
        )
        // Unknown fields and unrelated records survive the round trip.
        assertEquals("keep-me", doc.getJSONObject("custom").getString("note"))
        assertEquals(
            "Second Project",
            doc.getJSONObject("tables").getJSONObject("workspaces")
                .getJSONObject("ws-second").getString("title"),
        )

        // The same plan is stale after writing and must be rejected.
        try {
            WorkspaceRepair.apply(beforePlan)
            fail("stale plan must be rejected")
        } catch (_: IllegalStateException) {
        }
        val second = WorkspaceRepair.plan(dsh)
        assertFalse(second.hasChanges)
        assertEquals(2, second.skipCounts()[WorkspaceRepair.SkipReason.ALREADY_GROUPED])
        // Session log bytes were not touched.
        assertEquals(
            header("/root/workspace", "session-a") + "\nline-0\n",
            sessionLog("session-a").readText(),
        )
    }

    @Test
    fun applyRejectsStalePlanWithoutWritingOrBackingUp() {
        writeSession("session-a", "/root/workspace", lines = 2)
        val plan = WorkspaceRepair.plan(dsh)
        val changed = originalWorkspace + "\n".toByteArray()
        workspaceFile.writeBytes(changed)

        try {
            WorkspaceRepair.apply(plan)
            fail("stale plan must be rejected")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("预览后发生了变化"))
        }
        assertTrue(changed.contentEquals(workspaceFile.readBytes()))
        assertFalse(hasFileNamed("workspace.json.bak-"))
        assertFalse(hasFileNamed("workspace.json.tmp-"))
    }

    @Test
    fun corruptedOrMissingWorkspaceJsonFailsWithoutChangingAnything() {
        writeSession("session-a", "/root/workspace", lines = 2)
        val broken = "{broken".toByteArray()
        workspaceFile.writeBytes(broken)
        try {
            WorkspaceRepair.plan(dsh)
            fail("corrupted workspace.json must fail")
        } catch (_: IllegalStateException) {
        }
        assertTrue(broken.contentEquals(workspaceFile.readBytes()))
        assertFalse(hasFileNamed("workspace.json."))

        workspaceFile.delete()
        try {
            WorkspaceRepair.plan(dsh)
            fail("missing workspace.json must fail")
        } catch (_: IllegalStateException) {
        }
        assertFalse(workspaceFile.exists())
    }

    @Test
    fun emptyPlanIsRejectedByApply() {
        writeSession("session-blank", "/root/workspace", lines = 1)
        val plan = WorkspaceRepair.plan(dsh)
        assertTrue(plan.matches.isEmpty())
        try {
            WorkspaceRepair.apply(plan)
            fail("empty plan must not write")
        } catch (_: IllegalStateException) {
        }
        assertTrue(originalWorkspace.contentEquals(workspaceFile.readBytes()))
    }

    @Test
    fun plainJsonlLogsAreSupportedAndLeadingBlankLinesAreIgnored() {
        writeSession(
            "session-plain",
            "/root/workspace",
            lines = 2,
            raw = "\n" + header("/root/workspace", "session-plain") + "\n\ncontent\n",
        )
        val plan = WorkspaceRepair.plan(dsh)
        assertEquals(1, plan.matches.size)
        assertEquals("session-plain", plan.matches[0].sessionId)
    }

    private fun hasFileNamed(prefix: String): Boolean =
        workspaceFile.parentFile?.list()?.any { it.startsWith(prefix) } == true

    private fun workspaceJson(): String = """
        {
          "global": {
            "workspaceIds": ["ws-default", "ws-second"],
            "archivedSessionIds": ["session-archived"]
          },
          "tables": {
            "workspaces": {
              "ws-default": {
                "id": "ws-default",
                "title": "workspace",
                "defaultEnvironmentId": "env-default",
                "sessionIds": ["session-grouped"],
                "createdAt": "2027-01-01T00:00:00.000Z",
                "updatedAt": "2027-01-02T00:00:00.000Z"
              },
              "ws-second": {
                "id": "ws-second",
                "title": "Second Project",
                "defaultEnvironmentId": "env-second",
                "sessionIds": [],
                "createdAt": "2027-01-01T00:00:00.000Z",
                "updatedAt": "2027-01-02T00:00:00.000Z"
              }
            },
            "environments": {
              "env-default": {
                "id": "env-default",
                "resources": [{"kind": "dir", "path": "/root/workspace"}]
              },
              "env-second": {
                "id": "env-second",
                "resources": [{"kind": "dir", "path": "/root/workspace/projects/demo"}]
              }
            }
          },
          "custom": {"note": "keep-me"}
        }
    """.trimIndent() + "\n"

    private fun header(cwd: String, id: String): String =
        """{"type":"session","version":4,"id":"$id","cwd":"$cwd"}"""

    private fun writeSession(
        id: String,
        cwd: String,
        lines: Int,
        zstd: Boolean = false,
        raw: String? = null,
        rawBytes: ByteArray? = null,
        noLog: Boolean = false,
    ) {
        val dir = File(dsh, "sessions/--root-workspace--/$id").apply { mkdirs() }
        if (noLog) return
        val name = if (zstd) "session.v4.jsonl.zstd" else "session.v4.jsonl"
        val bytes = rawBytes ?: run {
            val text = raw ?: buildString {
                append(header(cwd, id))
                repeat(lines - 1) { append("\nline-").append(it) }
                append("\n")
            }
            val plain = text.toByteArray(Charsets.UTF_8)
            if (zstd) Zstd.compress(plain) else plain
        }
        File(dir, name).writeBytes(bytes)
    }

    private fun sessionLog(id: String): File =
        File(dsh, "sessions/--root-workspace--/$id/session.v4.jsonl")
}
