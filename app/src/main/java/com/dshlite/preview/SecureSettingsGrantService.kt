package com.dshlite.preview

import android.content.Context
import android.os.Binder
import android.os.Process

/**
 * Shizuku UserService entry. Shizuku instantiates this class in an isolated
 * process running as shell/root and returns its binder to our app. It grants
 * only WRITE_SECURE_SETTINGS to our own package, after checking the caller UID.
 *
 * No manifest registration is needed: Shizuku starts the class directly.
 */
class SecureSettingsGrantService(context: Context) : ISecureSettingsGrant.Stub() {
    private val appUid = context.applicationInfo.uid
    private val appPackage = context.packageName

    override fun grantWriteSecureSettings(userId: Int, packageName: String) {
        val caller = Binder.getCallingUid()
        if (caller != appUid && caller != Process.myUid()) {
            throw SecurityException("caller not allowed")
        }
        if (packageName != appPackage) throw SecurityException("package not allowed")
        if (userId < 0 || userId > 999) throw IllegalArgumentException("bad user id")

        val process = ProcessBuilder(
            "/system/bin/pm", "grant", "--user", userId.toString(),
            packageName, "android.permission.WRITE_SECURE_SETTINGS",
        ).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val code = process.waitFor()
        if (code != 0) {
            throw IllegalStateException("pm grant failed ($code): ${output.trim().take(300)}")
        }
    }
}
