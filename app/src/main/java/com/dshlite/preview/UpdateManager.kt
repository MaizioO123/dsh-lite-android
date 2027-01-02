package com.dshlite.preview

import android.app.Activity
import android.content.Context
import android.util.Log
import android.widget.Toast
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Orchestrates the APK update flow: check, prompt, download, verification and
 * system-installer hand-off. No silent installation and no runtime update.
 */
object UpdateManager {
    private const val TAG = "DshUpdate"
    private val checkLock = AtomicBoolean(false)
    private val installLock = AtomicBoolean(false)

    fun isChecking(): Boolean = checkLock.get()

    /** Called by MainActivity only after the DSH UI is loaded and the engine is running. */
    fun maybeAutoCheck(activity: Activity) {
        if (!usable(activity)) return
        if (EngineState.phase != "running") return
        val app = activity.applicationContext
        if (!UpdatePrefs.autoCheck(app)) return
        val now = System.currentTimeMillis()
        val lastChecked = UpdatePrefs.lastCheckAt(app).takeIf { it > 0 }
        val lastAttempt = UpdatePrefs.lastAttemptAt(app).takeIf { it > 0 }
        if (!UpdatePolicy.isAutoCheckDue(now, lastChecked, lastAttempt)) return
        startCheck(activity, manual = false)
    }

    fun manualCheck(activity: Activity) {
        if (!usable(activity)) return
        if (checkLock.get()) {
            toast(activity, "正在检查更新，请稍候")
            return
        }
        startCheck(activity, manual = true)
    }

    private fun startCheck(activity: Activity, manual: Boolean) {
        if (!checkLock.compareAndSet(false, true)) return
        val app = activity.applicationContext
        val progress = if (manual) UpdateUi.showChecking(activity) else null
        Thread({
            val result = try {
                UpdateChecker.check(app)
            } catch (e: Throwable) {
                Log.w(TAG, "update check failed: ${e.javaClass.simpleName}")
                UpdateCheckResult.Failure("检查更新失败")
            }
            val now = System.currentTimeMillis()
            UpdatePrefs.setLastAttemptAt(app, now)
            if (result is UpdateCheckResult.Available || result is UpdateCheckResult.UpToDate) {
                UpdatePrefs.setLastCheckAt(app, now)
            }
            checkLock.set(false)
            activity.runOnUiThread {
                progress?.let { if (it.isShowing) it.dismiss() }
                if (!usable(activity)) return@runOnUiThread
                when (result) {
                    is UpdateCheckResult.Available -> {
                        val skipped = result.release.versionCode <= UpdatePrefs.skippedVersionCode(app)
                        if (manual || !skipped) UpdateUi.showAvailableUpdate(activity, result)
                    }
                    is UpdateCheckResult.UpToDate ->
                        if (manual) UpdateUi.showUpToDate(activity, result.versionName)
                    is UpdateCheckResult.Failure ->
                        if (manual) UpdateUi.showCheckFailed(activity, result.message)
                }
            }
        }, "dsh-update-check").start()
    }

    /** Called from MainActivity/SettingsActivity.onResume. */
    fun onResume(activity: Activity) {
        if (!usable(activity)) return
        val app = activity.applicationContext
        if (UpdatePrefs.pendingPermission(app)) {
            if (UpdateInstaller.canRequestInstalls(app)) {
                UpdatePrefs.setPendingPermission(app, false)
                startInstallFromPrefs(activity)
            } else {
                UpdatePrefs.setPendingPermission(app, false)
                toast(activity, "需要允许 DSH Lite 安装应用才能继续更新")
            }
            return
        }
        if (UpdatePrefs.pendingInstallArmed(app)) {
            consumeArmedDownload(activity)
        }
    }

    /**
     * A closing dialog hands focus back before the next activity starts. Only
     * continue an already verified download here; the permission round-trip is
     * handled exclusively by onResume after the user returns from Settings.
     */
    fun onWindowFocusGained(activity: Activity) {
        if (!usable(activity)) return
        val app = activity.applicationContext
        if (!UpdatePrefs.pendingPermission(app) && UpdatePrefs.pendingInstallArmed(app)) {
            consumeArmedDownload(activity)
        }
    }

    fun startUpdate(activity: Activity, available: UpdateCheckResult.Available) {
        if (!usable(activity)) return
        val app = activity.applicationContext
        if (UpdateDownloadService.active) {
            toast(activity, "正在下载更新，请稍候")
            return
        }
        val current = runCatching { UpdateChecker.currentVersion(app) }.getOrNull()
        if (current != null && available.release.versionCode <= current.first) {
            UpdateUi.showUpToDate(activity, current.second)
            return
        }
        val cached = cachedDownload(app, available.release, available.asset)
        if (cached != null) {
            if (!installLock.compareAndSet(false, true)) {
                toast(activity, "正在准备安装，请稍候")
                return
            }
            beginVerifyAndInstallLocked(
                activity,
                cached,
                available.release.versionCode,
                available.release.versionName,
                available.asset.sha256,
            )
            return
        }
        UpdatePrefs.setPendingInstallArmed(app, false)
        UpdatePrefs.setPendingPermission(app, false)
        try {
            UpdateDownloadService.start(app, available.release, available.asset)
        } catch (e: Throwable) {
            Log.w(TAG, "start download failed: ${e.javaClass.simpleName}")
            UpdateUi.showDownloadFailed(activity, available, "无法开始下载更新")
            return
        }
        UpdateUi.showDownloadProgress(activity, available)
    }

    /** Called by the progress dialog and by onResume after the service finishes. */
    fun consumeArmedDownload(activity: Activity) {
        if (!usable(activity)) return
        val app = activity.applicationContext
        if (!UpdatePrefs.pendingInstallArmed(app)) return
        if (!installLock.compareAndSet(false, true)) return
        UpdatePrefs.setPendingInstallArmed(app, false)
        val path = UpdatePrefs.downloadedPath(app)
        val versionCode = UpdatePrefs.downloadedVersionCode(app)
        val versionName = UpdatePrefs.downloadedVersionName(app)
        val sha256 = UpdatePrefs.downloadedSha256(app)
        val file = path?.let(::File)
        if (file == null || versionCode <= 0 || sha256.isEmpty()) {
            UpdatePrefs.clearDownloaded(app)
            installLock.set(false)
            return
        }
        if (!isInUpdatesDir(app, file) || !file.isFile) {
            UpdatePrefs.clearDownloaded(app)
            installLock.set(false)
            toast(activity, "更新包不存在，请重新下载")
            return
        }
        beginVerifyAndInstallLocked(activity, file, versionCode, versionName, sha256)
    }

    private fun startInstallFromPrefs(activity: Activity) {
        if (!usable(activity)) return
        val app = activity.applicationContext
        if (!installLock.compareAndSet(false, true)) return
        val path = UpdatePrefs.downloadedPath(app)
        val versionCode = UpdatePrefs.downloadedVersionCode(app)
        val versionName = UpdatePrefs.downloadedVersionName(app)
        val sha256 = UpdatePrefs.downloadedSha256(app)
        val file = path?.let(::File)
        if (file == null || versionCode <= 0 || sha256.isEmpty() || !isInUpdatesDir(app, file) || !file.isFile) {
            UpdatePrefs.clearDownloaded(app)
            installLock.set(false)
            toast(activity, "更新包不存在，请重新检查更新")
            return
        }
        beginVerifyAndInstallLocked(activity, file, versionCode, versionName, sha256)
    }

    /** Caller must hold installLock; it is released when verification/launch ends. */
    private fun beginVerifyAndInstallLocked(
        activity: Activity,
        file: File,
        versionCode: Int,
        versionName: String,
        expectedSha256: String,
    ) {
        val app = activity.applicationContext
        Thread({
            try {
                var failure: String? = null
                var alreadyLatest = false
                val current = runCatching { UpdateChecker.currentVersion(app) }.getOrNull()
                if (current == null) {
                    failure = "无法读取当前版本"
                } else if (current.first >= versionCode) {
                    alreadyLatest = true
                } else {
                    val actualSha = runCatching { sha256(file) }.getOrNull()
                    if (actualSha == null || !actualSha.equals(expectedSha256, ignoreCase = true)) {
                        failure = "更新包校验失败"
                    } else {
                        val inspection = UpdateInstaller.inspect(app, file)
                        when {
                            !inspection.valid -> failure = "更新包无效"
                            inspection.packageName != app.packageName -> failure = "更新包包名不匹配"
                            inspection.versionCode != versionCode -> failure = "更新包版本不一致"
                            inspection.versionCode <= current.first -> alreadyLatest = true
                            inspection.signatureMatches == false -> failure = "更新包签名与当前应用不一致"
                        }
                    }
                }
                if (failure != null || alreadyLatest) {
                    runCatching { file.delete() }
                    UpdatePrefs.clearDownloaded(app)
                    activity.runOnUiThread {
                        if (!usable(activity)) return@runOnUiThread
                        if (alreadyLatest) {
                            UpdateUi.showUpToDate(activity, current?.second ?: "")
                        } else {
                            UpdateUi.showInstallFailed(activity, failure ?: "更新包校验失败")
                        }
                    }
                    return@Thread
                }
                if (!UpdateInstaller.canRequestInstalls(app)) {
                    activity.runOnUiThread {
                        if (!usable(activity)) return@runOnUiThread
                        UpdatePrefs.setPendingInstallArmed(app, false)
                        UpdateUi.showPermissionPrompt(activity)
                    }
                    return@Thread
                }
                UpdatePrefs.setPendingInstallArmed(app, false)
                UpdatePrefs.setPendingPermission(app, false)
                activity.runOnUiThread {
                    if (usable(activity)) {
                        Toast.makeText(activity, "正在准备安装…", Toast.LENGTH_SHORT).show()
                    }
                }
                val outcome = UpdateInstaller.install(app, file)
                activity.runOnUiThread {
                    if (!usable(activity)) return@runOnUiThread
                    when (outcome) {
                        UpdateInstallStart.Started -> Unit
                        UpdateInstallStart.NeedsPermission -> UpdateUi.showPermissionPrompt(activity)
                        is UpdateInstallStart.Failed -> UpdateUi.showInstallFailed(activity, outcome.message)
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "install preparation failed: ${e.javaClass.simpleName}")
                activity.runOnUiThread {
                    if (usable(activity)) UpdateUi.showInstallFailed(activity, "更新安装准备失败")
                }
            } finally {
                installLock.set(false)
            }
        }, "dsh-update-install").start()
    }

    private fun cachedDownload(
        context: Context,
        release: UpdateRelease,
        asset: UpdateAsset,
    ): File? {
        if (UpdatePrefs.downloadedVersionCode(context) != release.versionCode) return null
        if (!UpdatePrefs.downloadedSha256(context).equals(asset.sha256, ignoreCase = true)) return null
        val path = UpdatePrefs.downloadedPath(context) ?: return null
        val file = File(path)
        if (!isInUpdatesDir(context, file) || !file.isFile || file.length() != asset.size) return null
        return file
    }

    private fun isInUpdatesDir(context: Context, file: File): Boolean {
        val dir = File(context.cacheDir, "updates").canonicalFile
        val parent = file.canonicalFile.parentFile ?: return false
        return parent == dir
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun usable(activity: Activity): Boolean =
        !activity.isFinishing && !activity.isDestroyed

    private fun toast(activity: Activity, message: String) {
        if (!usable(activity)) return
        activity.runOnUiThread {
            if (usable(activity)) Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        }
    }
}
