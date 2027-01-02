package com.dshlite.preview

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdatePrefsTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("dsh_update", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        context.getSharedPreferences("dsh_update", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun autoCheckDefaultsOnAndPersists() {
        assertTrue(UpdatePrefs.autoCheck(context))
        UpdatePrefs.setAutoCheck(context, false)
        assertFalse(UpdatePrefs.autoCheck(context))
        UpdatePrefs.setAutoCheck(context, true)
        assertTrue(UpdatePrefs.autoCheck(context))
    }

    @Test
    fun tracksCheckTimesAndSkippedVersion() {
        assertEquals(0L, UpdatePrefs.lastCheckAt(context))
        assertEquals(0L, UpdatePrefs.lastAttemptAt(context))
        UpdatePrefs.setLastCheckAt(context, 1234L)
        UpdatePrefs.setLastAttemptAt(context, 5678L)
        UpdatePrefs.setSkippedVersionCode(context, 29)
        assertEquals(1234L, UpdatePrefs.lastCheckAt(context))
        assertEquals(5678L, UpdatePrefs.lastAttemptAt(context))
        assertEquals(29, UpdatePrefs.skippedVersionCode(context))
    }

    @Test
    fun downloadedStateAndPendingFlagsClearTogether() {
        UpdatePrefs.setDownloaded(context, "/tmp/update.apk", 29, "0.13.4", "abc")
        UpdatePrefs.setPendingInstallArmed(context, true)
        UpdatePrefs.setPendingPermission(context, true)
        assertEquals("/tmp/update.apk", UpdatePrefs.downloadedPath(context))
        assertEquals(29, UpdatePrefs.downloadedVersionCode(context))
        assertEquals("0.13.4", UpdatePrefs.downloadedVersionName(context))
        assertEquals("abc", UpdatePrefs.downloadedSha256(context))
        assertTrue(UpdatePrefs.pendingInstallArmed(context))
        assertTrue(UpdatePrefs.pendingPermission(context))

        UpdatePrefs.clearDownloaded(context)
        assertNull(UpdatePrefs.downloadedPath(context))
        assertEquals(0, UpdatePrefs.downloadedVersionCode(context))
        assertEquals("", UpdatePrefs.downloadedVersionName(context))
        assertEquals("", UpdatePrefs.downloadedSha256(context))
        assertFalse(UpdatePrefs.pendingInstallArmed(context))
        assertFalse(UpdatePrefs.pendingPermission(context))
    }
}
