package com.dshlite.preview

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Process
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
                snapshot()
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // No background event collection; tools query the live window on demand.
    }

    override fun onInterrupt() {
        log("service interrupted ${snapshot()}")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        log("service unbound ${snapshot()}")
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        log("service destroyed ${snapshot()}")
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun snapshot(): String {
        val sysEnabled = runCatching {
            Settings.Secure.getInt(contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, -1)
        }.getOrDefault(-1)
        val list = runCatching {
            Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull() ?: "(null)"
        val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        val ids = runCatching {
            am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                ?.joinToString(";") { it.id ?: "?" } ?: ""
        }.getOrDefault("")
        return "pid=${Process.myPid()} sysEnabled=$sysEnabled amEnabled=${am?.isEnabled == true} " +
            "enabledList=$list managerServices=$ids"
    }

    private fun log(message: String) {
        runCatching {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
            val line = "[${fmt.format(Date())}] $message\n"
            LogFiles.append(File(File(filesDir, "logs"), "accessibility.log"), line, LogFiles.MAX_A11Y_LOG)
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
         * A connected service is usable even if the settings cache is stale.
         * Otherwise the system accessibility switch must actually be on: a
         * leftover entry in ENABLED_ACCESSIBILITY_SERVICES does not mean the
         * service is enabled (Android 17 / vivo can leave the list behind with
         * accessibility_enabled=0 and AccessibilityManager disabled).
         */
        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            if (am?.isEnabled != true) return false
            return inSettingsList(context) || reportedByManager(context)
        }

        fun isConnected(): Boolean = instance != null
    }
}
