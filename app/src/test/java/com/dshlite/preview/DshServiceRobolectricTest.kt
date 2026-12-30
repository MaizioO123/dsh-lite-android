package com.dshlite.preview

import android.app.Service
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DshServiceRobolectricTest {
    @Test
    fun keepAwakePreferenceDefaultsOnAndFollowsTheSetting() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences(DataPermissions.PREFS, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val controller = Robolectric.buildService(DshService::class.java).create()
        val service = controller.get()
        try {
            assertTrue(service.keepAwakeEnabled())
            prefs.edit().putBoolean(DshService.PREF_KEEP_AWAKE, false).commit()
            assertFalse(service.keepAwakeEnabled())
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun nullStartIntentDoesNotLaunchTheEngine() {
        val controller = Robolectric.buildService(DshService::class.java).create()
        try {
            val result = controller.get().onStartCommand(null, 0, 1)
            assertEquals(Service.START_NOT_STICKY, result)
        } finally {
            controller.destroy()
        }
    }
}
