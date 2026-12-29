package com.dshlite.preview

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

/**
 * Accessibility service used for the phone-control tools (read UI tree,
 * gestures, text input, screenshots). Everything the model can do through it
 * is gated by ControlTools: accessibility permission + control master switch +
 * native confirmation overlay + sensitive-screen blocking + audit log.
 */
class DshAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // No background event collection; tools query the live window on demand.
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        var instance: DshAccessibilityService? = null

        fun componentName(context: Context): String =
            ComponentName(context, DshAccessibilityService::class.java).flattenToString()

        fun isEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val component = componentName(context)
            return flat.split(':').any { it.equals(component, ignoreCase = true) }
        }
    }
}
