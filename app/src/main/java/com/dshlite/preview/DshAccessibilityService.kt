package com.dshlite.preview

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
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
        super.onServiceConnected()
        instance = this
        log(
            "service connected capabilities=${runCatching { serviceInfo?.capabilities }.getOrNull()} " +
                "enabledList=${rawEnabledList(this)}"
        )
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

        fun rawEnabledList(context: Context): String =
            Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: ""

        /**
         * Settings may store either "pkg/pkg.Service" or the short "pkg/.Service"
         * form; compare parsed components instead of raw strings.
         */
        fun inSettingsList(context: Context): Boolean {
            val self = ComponentName(context, DshAccessibilityService::class.java)
            return rawEnabledList(context).split(':').any {
                ComponentIds.matches(it, self.packageName, self.className)
            }
        }

        fun reportedByManager(context: Context): Boolean = runCatching {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
                ?: return false
            val self = ComponentName(context, DshAccessibilityService::class.java)
            am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .orEmpty()
                .any { info ->
                    val id = info.id ?: return@any false
                    val parsed = ComponentName.unflattenFromString(id) ?: return@any false
                    parsed == self
                }
        }.getOrDefault(false)

        /**
         * A connected service is usable even if the settings cache is stale;
         * otherwise accept either the settings list or AccessibilityManager.
         */
        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            return inSettingsList(context) || reportedByManager(context)
        }

        fun isConnected(): Boolean = instance != null
    }
}
