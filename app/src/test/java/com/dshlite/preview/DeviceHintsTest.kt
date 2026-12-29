package com.dshlite.preview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceHintsTest {
    @Test
    fun flagsVivoFamilyAndNewAndroid() {
        assertTrue(DeviceHints.shouldShowVivoA11yGuide("vivo", 37))
        assertTrue(DeviceHints.shouldShowVivoA11yGuide("iQOO", 37))
        assertTrue(DeviceHints.shouldShowVivoA11yGuide("vivo", 33))
        assertFalse(DeviceHints.shouldShowVivoA11yGuide("vivo", 32))
        assertFalse(DeviceHints.shouldShowVivoA11yGuide("samsung", 37))
        assertFalse(DeviceHints.shouldShowVivoA11yGuide("Google", 37))
    }

    @Test
    fun guideMentionsAutoRestoreState() {
        val on = DeviceHints.vivoA11yGuide(37, autoRestoreEnabled = true, autoRestoreGranted = true)
        assertTrue(on.contains("已开启"))
        assertTrue(on.contains("自动写回"))
        val off = DeviceHints.vivoA11yGuide(37, autoRestoreEnabled = false, autoRestoreGranted = false)
        assertTrue(off.contains("WRITE_SECURE_SETTINGS"))
        assertTrue(off.contains("自动恢复"))
    }
}
