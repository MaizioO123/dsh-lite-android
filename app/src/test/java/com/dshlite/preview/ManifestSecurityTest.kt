package com.dshlite.preview

import android.content.ComponentName
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ManifestSecurityTest {
    @Test
    fun settingsIsNotExportedToOtherApps() {
        val context = RuntimeEnvironment.getApplication()
        val info = context.packageManager.getActivityInfo(
            ComponentName(context, SettingsActivity::class.java),
            0,
        )
        assertFalse(info.exported)
    }
}
