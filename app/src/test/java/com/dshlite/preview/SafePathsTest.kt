package com.dshlite.preview

import org.junit.Assert.assertEquals
import org.junit.Test

class SafePathsTest {
    @Test
    fun keepsNormalRelativePath() {
        assertEquals("notes/todo.md", SafePaths.cleanRelativePath("notes/todo.md"))
    }

    @Test
    fun trimsDotsAndEmptySegments() {
        assertEquals("notes/todo.md", SafePaths.cleanRelativePath(" /notes//todo.md/ "))
        assertEquals("a/b", SafePaths.cleanRelativePath("./a/./b"))
        assertEquals("", SafePaths.cleanRelativePath(""))
    }

    @Test
    fun allowsNamesContainingDoubleDots() {
        assertEquals("a..b/c", SafePaths.cleanRelativePath("a..b/c"))
    }

    @Test
    fun rejectsParentDirectorySegments() {
        for (bad in listOf("..", "../secret.txt", "a/../b", "a/..")) {
            var thrown = false
            try {
                SafePaths.cleanRelativePath(bad)
            } catch (e: ToolFailureException) {
                thrown = true
            }
            assertEquals("should reject $bad", true, thrown)
        }
    }
}
