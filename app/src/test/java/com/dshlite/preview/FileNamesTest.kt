package com.dshlite.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNamesTest {
    @Test
    fun keepsSimpleName() {
        assertEquals("report.csv", FileNames.sanitize("report.csv"))
    }

    @Test
    fun keepsChineseNames() {
        assertEquals("报告.txt", FileNames.sanitize("报告.txt"))
    }

    @Test
    fun replacesPathSeparatorsAndReservedCharacters() {
        assertEquals("a_b_c_d_e.txt", FileNames.sanitize("a/b\\c:d*e.txt"))
        assertEquals("a_b_c_d_e", FileNames.sanitize("a?b\"c<d>e"))
    }

    @Test
    fun replacesControlCharacters() {
        assertEquals("a_b", FileNames.sanitize("a\u0001b"))
    }

    @Test
    fun trimsWhitespaceAndLeadingDots() {
        assertEquals("hidden.txt", FileNames.sanitize("  ..hidden.txt  "))
        assertEquals("", FileNames.sanitize("   "))
    }

    @Test
    fun truncatesLongNamesButKeepsExtension() {
        val result = FileNames.sanitize("a".repeat(200) + ".txt")
        assertEquals(120, result.length)
        assertTrue(result.endsWith(".txt"))
    }

    @Test
    fun truncatesLongNamesWithLongExtension() {
        val result = FileNames.sanitize("a".repeat(200) + ".abcdefghijklmnop")
        assertEquals(120, result.length)
        assertTrue(result.all { it == 'a' })
    }
}
