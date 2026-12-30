package com.dshlite.preview

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Opt-in restoration of DshAccessibilityService, modelled on DSH Go's
 * A11yKeeper: when the system removes our entry from
 * ENABLED_ACCESSIBILITY_SERVICES, write it back; when it remains listed but
 * stays unbound, remove and re-add it so the system binds it afresh.
 *
 * Requires WRITE_SECURE_SETTINGS, obtainable only through ADB or Shizuku
 * (the Settings page provides both). Like DSH Go, turning this on means that
 * switching accessibility off in system settings will be undone; the user can
 * turn auto-restore off in DSH Lite. A force-stop closes accessibility too;
 * reopening DSH Lite restores it.
 */
object AccessibilityKeeper {
    private const val TAG = "DshA11yKeeper"
    private const val KEY_AUTO_RESTORE = "a11y_auto_restore"
    private const val REBIND_GAP_MS = 1_000L

    private val lock = Any()
    private var plan: KeeperPlan? = null
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "dsh-a11y-keeper").apply { isDaemon = true }
    }

    fun wanted(context: Context): Boolean =
        context.getSharedPreferences(DataPermissions.PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_RESTORE, false)

    fun setWanted(context: Context, value: Boolean) {
        context.getSharedPreferences(DataPermissions.PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_RESTORE, value).apply()
    }

    fun granted(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    /** Run one restore pass on a background thread. */
    fun checkInBackground(context: Context) {
        val app = context.applicationContext
        worker.execute { runCatching { check(app) } }
    }

    fun check(context: Context): Boolean = synchronized(lock) {
        val app = context.applicationContext
        val on = wanted(app)
        val granted = granted(app)
        val connected = DshAccessibilityService.isConnected()
        val keeper = plan ?: KeeperPlan(
            app.packageName,
            DshAccessibilityService::class.java.name,
        ).also { plan = it }
        val list = if (on && granted) read(app) else null
        val step = keeper.next(on, granted, list, connected, SystemClock.elapsedRealtime())
        try {
            when (step) {
                KeeperPlan.Step.NONE -> on && granted
                KeeperPlan.Step.ADD -> {
                    if (!writeIfAllowed(app, keeper, enable = true)) {
                        false
                    } else {
                        log(app, "re-added service to enabled_accessibility_services")
                        true
                    }
                }
                KeeperPlan.Step.REBIND -> {
                    if (!writeIfAllowed(app, keeper, enable = false)) {
                        false
                    } else {
                        // Give the system time to observe the removal before adding it back.
                        SystemClock.sleep(REBIND_GAP_MS)
                        if (!writeIfAllowed(app, keeper, enable = true)) {
                            false
                        } else {
                            log(app, "rebound service (removed then re-added)")
                            true
                        }
                    }
                }
            }
        } catch (e: Exception) {
            log(app, "restore failed: ${e.message ?: e.javaClass.simpleName}")
            false
        }
    }

    private fun writeIfAllowed(app: Context, keeper: KeeperPlan, enable: Boolean): Boolean {
        if (!wanted(app) || !granted(app)) return false
        val current = read(app)
        val next = if (enable) keeper.withMe(current) else keeper.withoutMe(current)
        val listWritten = Settings.Secure.putString(
            app.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            next,
        )
        if (!listWritten) return false
        if (enable) {
            Settings.Secure.putInt(app.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        }
        return true
    }

    private fun read(app: Context): String? = runCatching {
        Settings.Secure.getString(
            app.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        )
    }.getOrNull()

    private fun log(app: Context, message: String) {
        try {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
            val line = "[${fmt.format(Date())}] keeper: $message\n"
            LogFiles.append(File(File(app.filesDir, "logs"), "accessibility.log"), line, LogFiles.MAX_A11Y_LOG)
        } catch (e: Exception) {
            Log.w(TAG, "log failed", e)
        }
    }
}

/** Pure keeper decisions; kept free of Android types for JVM unit tests. */
class KeeperPlan(private val pkg: String, private val cls: String) {
    enum class Step { NONE, ADD, REBIND }

    private val me = "$pkg/$cls"
    private var unboundSince = NEVER
    private var heldSince = NEVER
    private var writes = 0
    private var nextAt = 0L

    fun next(on: Boolean, granted: Boolean, list: String?, connected: Boolean, now: Long): Step {
        if (!on || !granted) {
            unboundSince = NEVER
            heldSince = NEVER
            writes = 0
            nextAt = 0L
            return Step.NONE
        }
        if (connected) {
            unboundSince = NEVER
            if (heldSince == NEVER) heldSince = now
            if (now - heldSince >= STABLE_MS) {
                writes = 0
                nextAt = 0L
            }
            return Step.NONE
        }
        heldSince = NEVER
        val step = if (!listed(list)) {
            Step.ADD
        } else {
            if (unboundSince == NEVER) unboundSince = now
            if (now - unboundSince < UNBOUND_MS) return Step.NONE
            Step.REBIND
        }
        if (now < nextAt) return Step.NONE
        writes = (writes + 1).coerceAtMost(8)
        nextAt = now + backoff(writes)
        unboundSince = NEVER
        return step
    }

    fun listed(list: String?): Boolean =
        list.orEmpty().split(':').any { ComponentIds.matches(it, pkg, cls) }

    fun withMe(list: String?): String = when {
        listed(list) -> list.orEmpty()
        list.isNullOrEmpty() -> me
        else -> "$list:$me"
    }

    fun withoutMe(list: String?): String = list.orEmpty().split(':')
        .filterNot { ComponentIds.matches(it, pkg, cls) }
        .joinToString(":")

    companion object {
        private const val NEVER = Long.MIN_VALUE

        const val UNBOUND_MS = 10_000L
        const val STABLE_MS = 60_000L
        private const val FIRST_WAIT_MS = 5_000L
        private const val MAX_WAIT_MS = 10 * 60_000L

        fun backoff(n: Int): Long =
            minOf(FIRST_WAIT_MS shl (n - 1).coerceIn(0, 7), MAX_WAIT_MS)
    }
}
