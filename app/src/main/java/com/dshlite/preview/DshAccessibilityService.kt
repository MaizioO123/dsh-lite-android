package com.dshlite.preview

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Accessibility service used for the phone-control tools (read UI tree,
 * gestures, text input, screenshots). Everything the model can do through it
 * is gated by ControlTools: accessibility permission + control master switch +
 * native confirmation overlay + sensitive-screen blocking + audit log.
 */
class DshAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        instance = this
        log("service connected capabilities=${runCatching { serviceInfo?.capabilities }.getOrNull()}")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // No background event collection; tools query the live window on demand.
    }

    override fun onInterrupt() {
        log("service interrupted")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        log("service unbound")
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        log("service destroyed")
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun log(message: String) {
        runCatching {
            val dir = File(filesDir, "logs").apply { mkdirs() }
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
            File(dir, "accessibility.log").appendText("[${fmt.format(Date())}] $message\n")
        }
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

        fun isConnected(): Boolean = instance != null
    }
}
