package com.dshlite.preview

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WorkspaceFilesInstrumentedTest {
    private lateinit var context: Context
    private lateinit var parent: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        parent = File(context.cacheDir, "workspace-files-test-${UUID.randomUUID()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        runCatching { parent.deleteRecursively() }
    }

    @Test
    fun importNeverOverwritesAndAddsSuffixes() {
        val dest = File(parent, "workspace").apply { mkdirs() }
        File(dest, "note.txt").writeText("existing")
        val first = File(File(parent, "source-a").apply { mkdirs() }, "note.txt").apply { writeText("first") }
        val second = File(File(parent, "source-b").apply { mkdirs() }, "note.txt").apply { writeText("second") }

        val result = WorkspaceFiles.importUris(
            context, listOf(Uri.fromFile(first), Uri.fromFile(second)), dest,
        )

        assertEquals(2, result.imported)
        assertEquals(0, result.skipped)
        assertEquals("existing", File(dest, "note.txt").readText())
        assertEquals("first", File(dest, "note-1.txt").readText())
        assertEquals("second", File(dest, "note-2.txt").readText())
    }

    @Test
    fun sharedTextIsSavedToInbox() {
        val inbox = File(parent, "Inbox")
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "shared note")
        }
        val result = WorkspaceFiles.importShared(context, intent, inbox)
        assertEquals(1, result.imported)
        val files = inbox.listFiles().orEmpty().filter { it.isFile }
        assertEquals(1, files.size)
        assertTrue(files.single().name.startsWith("shared-"))
        assertEquals("shared note", files.single().readText())
    }

    @Test
    fun sharedFileIsCopiedToInbox() {
        val inbox = File(parent, "Inbox-file")
        val source = File(parent, "shared-file.txt").apply { writeText("file share content") }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, Uri.fromFile(source))
        }
        val result = WorkspaceFiles.importShared(context, intent, inbox)
        assertEquals(1, result.imported)
        assertEquals("file share content", File(inbox, "shared-file.txt").readText())
    }
}
