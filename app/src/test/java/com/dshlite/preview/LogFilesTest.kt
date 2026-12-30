package com.dshlite.preview

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LogFilesTest {
    private lateinit var parent: File
    private lateinit var log: File

    @Before
    fun setUp() {
        parent = Files.createTempDirectory("log-files-test-").toFile()
        log = File(parent, "test.log")
    }

    @After
    fun tearDown() {
        runCatching { parent.deleteRecursively() }
    }

    @Test
    fun rotatesAtALineBoundaryAndKeepsTheLatestCompleteLines() {
        val max = 256L
        for (i in 1..200) {
            LogFiles.append(log, "line-$i-${"x".repeat(20)}\n", max)
        }
        val text = log.readText()
        val lines = text.lines().filter { it.isNotEmpty() }

        assertTrue(log.length() <= max)
        assertTrue(lines.isNotEmpty())
        assertTrue(lines.all { Regex("line-\\d+-x+").matches(it) })
        assertTrue(lines.last().startsWith("line-200-"))
        assertTrue(lines.size < 200)
    }

    @Test
    fun rotationKeepsUtf8CharactersIntact() {
        val max = 256L
        for (i in 1..120) {
            LogFiles.append(log, "日志-$i-你好世界\n", max)
        }
        val text = log.readText()
        assertTrue(log.length() <= max)
        assertFalse(text.contains('\uFFFD'))
        assertTrue(text.lines().filter { it.isNotBlank() }.all { it.matches(Regex("日志-\\d+-你好世界")) })
    }

    @Test
    fun appendsNormallyBelowTheLimit() {
        LogFiles.append(log, "first\n", 1024)
        LogFiles.append(log, "second\n", 1024)
        assertEquals("first\nsecond\n", log.readText())
    }
}
