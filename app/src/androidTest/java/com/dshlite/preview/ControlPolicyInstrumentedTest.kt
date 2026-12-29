package com.dshlite.preview

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ControlPolicyInstrumentedTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("dsh_lite_control_policy", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @After
    fun tearDown() {
        context.getSharedPreferences("dsh_lite_control_policy", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun blockListAllowListAndBuiltInSensitiveApps() {
        assertTrue(ControlPolicy.evaluate(context, "com.android.settings").blocked)
        assertFalse(ControlPolicy.evaluate(context, "com.example.demo").blocked)

        ControlPolicy.setBlockedPackages(context, setOf("com.example.demo"))
        assertTrue(ControlPolicy.evaluate(context, "com.example.demo").blocked)
        assertTrue(ControlPolicy.evaluate(context, "com.example.other").blocked.not())

        ControlPolicy.setBlockedPackages(context, emptySet())
        ControlPolicy.setAllowedPackages(context, setOf("com.example.demo"))
        ControlPolicy.setAllowlistMode(context, true)
        assertFalse(ControlPolicy.evaluate(context, "com.example.demo").blocked)
        assertTrue(ControlPolicy.evaluate(context, "com.example.other").blocked)

        // Built-in sensitive apps can never be allow-listed.
        ControlPolicy.setAllowedPackages(context, setOf("com.android.settings"))
        assertTrue(ControlPolicy.evaluate(context, "com.android.settings").blocked)
    }

    @Test
    fun confirmationCategoriesDefaultOnAndCanBeChanged() {
        for (tool in listOf("screen_shot", "tap", "swipe", "input_text", "press_key", "open_app")) {
            assertTrue(ControlPolicy.requiresConfirmation(context, tool))
        }
        ControlPolicy.setRequiresConfirmation(context, ControlPolicy.Category.TOUCH, false)
        assertFalse(ControlPolicy.requiresConfirmation(context, "tap"))
        assertFalse(ControlPolicy.requiresConfirmation(context, "swipe"))
        assertTrue(ControlPolicy.requiresConfirmation(context, "screen_shot"))
        assertTrue(ControlPolicy.confirmationSummary(context).contains("点击 / 滑动=免确认"))

        ControlPolicy.setRequiresConfirmation(context, ControlPolicy.Category.TOUCH, true)
        assertTrue(ControlPolicy.requiresConfirmation(context, "tap"))
    }
}
