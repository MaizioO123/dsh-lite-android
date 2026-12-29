package com.dshlite.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComponentIdsTest {
    private val pkg = "com.dshlite.preview"
    private val cls = "com.dshlite.preview.DshAccessibilityService"

    @Test
    fun matchesFullForm() {
        assertTrue(ComponentIds.matches("$pkg/$cls", pkg, cls))
    }

    @Test
    fun matchesShortFormWrittenBySystem() {
        assertTrue(ComponentIds.matches("$pkg/.DshAccessibilityService", pkg, cls))
    }

    @Test
    fun ignoresSurroundingWhitespace() {
        assertTrue(ComponentIds.matches("  $pkg/.DshAccessibilityService  ", pkg, cls))
    }

    @Test
    fun rejectsOtherPackagesAndServices() {
        assertFalse(ComponentIds.matches("com.other.app/com.other.app.DshAccessibilityService", pkg, cls))
        assertFalse(ComponentIds.matches("$pkg/.OtherService", pkg, cls))
        assertFalse(ComponentIds.matches("$pkg/com.dshlite.previewx.DshAccessibilityService", pkg, cls))
    }

    @Test
    fun rejectsMalformedEntries() {
        assertFalse(ComponentIds.matches("", pkg, cls))
        assertFalse(ComponentIds.matches("$pkg", pkg, cls))
        assertFalse(ComponentIds.matches("$pkg/", pkg, cls))
        assertFalse(ComponentIds.matches("/$cls", pkg, cls))
    }

    @Test
    fun extractsFullyQualifiedClassName() {
        assertEquals(cls, ComponentIds.extractClass("$pkg/.DshAccessibilityService"))
        assertEquals(cls, ComponentIds.extractClass("$pkg/$cls"))
        assertEquals(null, ComponentIds.extractClass("no-separator"))
    }
}
