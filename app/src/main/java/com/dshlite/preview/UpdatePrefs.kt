package com.dshlite.preview

import android.content.Context

/** Persistent, app-private state for the APK update checker/downloader. */
object UpdatePrefs {
    private const val FILE = "dsh_update"
    private const val KEY_AUTO_CHECK = "auto_check"
    private const val KEY_LAST_CHECK = "last_check_at"
    private const val KEY_LAST_ATTEMPT = "last_attempt_at"
    private const val KEY_SKIPPED_VERSION = "skipped_version_code"
    private const val KEY_DOWNLOADED_PATH = "downloaded_path"
    private const val KEY_DOWNLOADED_VERSION_CODE = "downloaded_version_code"
    private const val KEY_DOWNLOADED_VERSION_NAME = "downloaded_version_name"
    private const val KEY_DOWNLOADED_SHA256 = "downloaded_sha256"
    private const val KEY_PENDING_INSTALL_ARMED = "pending_install_armed"
    private const val KEY_PENDING_PERMISSION = "pending_permission"

    private fun prefs(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun autoCheck(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_CHECK, true)

    fun setAutoCheck(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_CHECK, value).apply()
    }

    fun lastCheckAt(context: Context): Long =
        prefs(context).getLong(KEY_LAST_CHECK, 0L)

    fun setLastCheckAt(context: Context, value: Long) {
        prefs(context).edit().putLong(KEY_LAST_CHECK, value).apply()
    }

    fun lastAttemptAt(context: Context): Long =
        prefs(context).getLong(KEY_LAST_ATTEMPT, 0L)

    fun setLastAttemptAt(context: Context, value: Long) {
        prefs(context).edit().putLong(KEY_LAST_ATTEMPT, value).apply()
    }

    fun skippedVersionCode(context: Context): Int =
        prefs(context).getInt(KEY_SKIPPED_VERSION, 0)

    fun setSkippedVersionCode(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_SKIPPED_VERSION, value).apply()
    }

    fun downloadedPath(context: Context): String? =
        prefs(context).getString(KEY_DOWNLOADED_PATH, null)

    fun downloadedVersionCode(context: Context): Int =
        prefs(context).getInt(KEY_DOWNLOADED_VERSION_CODE, 0)

    fun downloadedVersionName(context: Context): String =
        prefs(context).getString(KEY_DOWNLOADED_VERSION_NAME, "") ?: ""

    fun downloadedSha256(context: Context): String =
        prefs(context).getString(KEY_DOWNLOADED_SHA256, "") ?: ""

    fun setDownloaded(
        context: Context,
        path: String,
        versionCode: Int,
        versionName: String,
        sha256: String,
    ) {
        prefs(context).edit()
            .putString(KEY_DOWNLOADED_PATH, path)
            .putInt(KEY_DOWNLOADED_VERSION_CODE, versionCode)
            .putString(KEY_DOWNLOADED_VERSION_NAME, versionName)
            .putString(KEY_DOWNLOADED_SHA256, sha256)
            .apply()
    }

    fun clearDownloaded(context: Context) {
        prefs(context).edit()
            .remove(KEY_DOWNLOADED_PATH)
            .remove(KEY_DOWNLOADED_VERSION_CODE)
            .remove(KEY_DOWNLOADED_VERSION_NAME)
            .remove(KEY_DOWNLOADED_SHA256)
            .remove(KEY_PENDING_INSTALL_ARMED)
            .remove(KEY_PENDING_PERMISSION)
            .apply()
    }

    fun pendingInstallArmed(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PENDING_INSTALL_ARMED, false)

    fun setPendingInstallArmed(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_PENDING_INSTALL_ARMED, value).apply()
    }

    fun pendingPermission(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PENDING_PERMISSION, false)

    fun setPendingPermission(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_PENDING_PERMISSION, value).apply()
    }
}
