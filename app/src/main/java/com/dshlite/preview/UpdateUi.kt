package com.dshlite.preview

import android.app.Activity
import android.app.AlertDialog
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

/** Native dialogs for update checking/downloading; the official Web UI is not touched. */
@SuppressLint("SetTextI18n")
object UpdateUi {
    private const val LATEST_RELEASE_PAGE =
        "https://github.com/MaizioO123/dsh-lite-android/releases/latest"

    internal fun showChecking(activity: Activity): AlertDialog? {
        if (!usable(activity)) return null
        return AlertDialog.Builder(activity)
            .setTitle("检查更新")
            .setMessage("正在检查更新…")
            .setCancelable(false)
            .show()
    }

    internal fun showAvailableUpdate(activity: Activity, available: UpdateCheckResult.Available) {
        if (!usable(activity)) return
        val currentName = runCatching { UpdateChecker.currentVersion(activity).second }.getOrDefault("?")
        val release = available.release
        val notes = release.releaseNotes.trim().ifEmpty { "本次更新没有附加说明。" }
        val message = "当前版本：$currentName\n" +
            "新版本：${release.versionName}（versionCode ${release.versionCode}）\n\n" +
            "$notes\n\n" +
            "点击“立即更新”下载并校验安装包；校验通过后会打开系统安装确认窗口，安装仍需你在系统弹窗中确认。"
        val text = TextView(activity).apply {
            this.text = message
            textSize = 14f
            setLineSpacing(0f, 1.25f)
            val pad = dp(activity, 20)
            setPadding(pad, dp(activity, 4), pad, 0)
        }
        val scroller = ScrollView(activity).apply {
            addView(text, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(activity)
            .setTitle("发现新版本 ${release.versionName}")
            .setView(scroller)
            .setPositiveButton("立即更新") { _, _ -> UpdateManager.startUpdate(activity, available) }
            .setNeutralButton("跳过此版本") { _, _ ->
                UpdatePrefs.setSkippedVersionCode(activity.applicationContext, release.versionCode)
                Toast.makeText(activity, "已跳过 ${release.versionName}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("稍后", null)
            .show()
    }

    internal fun showUpToDate(activity: Activity, versionName: String) {
        if (!usable(activity)) return
        val label = versionName.ifBlank { "?" }
        AlertDialog.Builder(activity)
            .setTitle("已是最新版本")
            .setMessage("当前版本 v$label 已是最新版本。")
            .setPositiveButton("好", null)
            .show()
    }

    internal fun showCheckFailed(activity: Activity, message: String) {
        if (!usable(activity)) return
        AlertDialog.Builder(activity)
            .setTitle("暂时检查不了更新")
            .setMessage("$message\n\n请检查网络后重试，或打开发布页手动查看。")
            .setPositiveButton("重试") { _, _ -> UpdateManager.manualCheck(activity) }
            .setNeutralButton("打开发布页") { _, _ -> openUrl(activity, LATEST_RELEASE_PAGE) }
            .setNegativeButton("关闭", null)
            .show()
    }

    internal fun showDownloadProgress(activity: Activity, available: UpdateCheckResult.Available) {
        if (!usable(activity)) return
        val density = activity.resources.displayMetrics.density
        fun px(value: Int) = (value * density).roundToInt()
        val status = TextView(activity).apply {
            text = "正在准备下载…"
            textSize = 14f
        }
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = true
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(24), px(12), px(24), 0)
            addView(status, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(bar, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = px(12)
            })
        }
        val handler = Handler(Looper.getMainLooper())
        var stopped = false
        lateinit var poll: Runnable
        fun stopPolling() {
            if (stopped) return
            stopped = true
            handler.removeCallbacks(poll)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("正在下载更新 ${available.release.versionName}")
            .setView(content)
            .setCancelable(false)
            .setNegativeButton("取消下载") { _, _ ->
                UpdateDownloadService.cancel(activity.applicationContext)
            }
            .create()
        poll = object : Runnable {
            override fun run() {
                if (stopped || !dialog.isShowing) return
                val s = UpdateDownloadService.state
                if (s.versionCode == available.release.versionCode) {
                    when (s.phase) {
                        UpdateDownloadService.Phase.COMPLETED -> {
                            stopPolling()
                            dialog.dismiss()
                            // Closing a dialog hands window focus back
                            // asynchronously. The activity also re-checks this
                            // armed download from onResume/onWindowFocusChanged,
                            // so a backgrounded activity stays quiet.
                            handler.postDelayed({
                                if (usable(activity) && activity.hasWindowFocus()) {
                                    UpdateManager.consumeArmedDownload(activity)
                                }
                            }, 300)
                            return
                        }
                        UpdateDownloadService.Phase.FAILED -> {
                            stopPolling()
                            dialog.dismiss()
                            handler.postDelayed({
                                if (usable(activity)) {
                                    showDownloadFailed(activity, available, s.message ?: "下载失败")
                                }
                            }, 300)
                            return
                        }
                        UpdateDownloadService.Phase.CANCELLED -> {
                            stopPolling()
                            dialog.dismiss()
                            return
                        }
                        UpdateDownloadService.Phase.VERIFYING -> {
                            bar.isIndeterminate = true
                            status.text = "正在校验更新包…"
                        }
                        UpdateDownloadService.Phase.DOWNLOADING -> {
                            if (s.total > 0) {
                                val percent = ((s.received * 100) / s.total).toInt().coerceIn(0, 100)
                                bar.isIndeterminate = false
                                bar.progress = percent
                                status.text = "$percent%（${StorageReport.formatBytes(s.received)} / " +
                                    "${StorageReport.formatBytes(s.total)}）"
                            } else {
                                bar.isIndeterminate = true
                                status.text = "已下载 ${StorageReport.formatBytes(s.received)}"
                            }
                        }
                        UpdateDownloadService.Phase.IDLE -> {
                            bar.isIndeterminate = true
                            status.text = "正在准备下载…"
                        }
                    }
                }
                handler.postDelayed(this, 200)
            }
        }
        dialog.setOnDismissListener { stopPolling() }
        dialog.show()
        handler.post(poll)
    }

    internal fun showDownloadFailed(
        activity: Activity,
        available: UpdateCheckResult.Available,
        message: String,
    ) {
        if (!usable(activity)) return
        val builder = AlertDialog.Builder(activity)
            .setTitle("下载更新失败")
            .setMessage("$message\n\n请检查网络或存储空间后重试。")
            .setPositiveButton("重试") { _, _ -> UpdateManager.startUpdate(activity, available) }
            .setNegativeButton("关闭", null)
        if (available.release.releaseUrl.isNotBlank()) {
            builder.setNeutralButton("打开发布页") { _, _ ->
                openUrl(activity, available.release.releaseUrl)
            }
        }
        builder.show()
    }

    internal fun showPermissionPrompt(activity: Activity) {
        if (!usable(activity)) return
        AlertDialog.Builder(activity)
            .setTitle("需要允许安装应用")
            .setMessage("为了打开系统更新确认，需要允许 DSH Lite“安装未知应用”。\n\n" +
                "点击“去开启”后，在系统页面允许 DSH Lite 安装应用，再返回应用会继续。\n\n" +
                "系统安装器仍会再次要求你确认，本应用不会自动安装。")
            .setPositiveButton("去开启") { _, _ ->
                UpdatePrefs.setPendingPermission(activity.applicationContext, true)
                if (!UpdateInstaller.openInstallPermission(activity)) {
                    UpdatePrefs.setPendingPermission(activity.applicationContext, false)
                    Toast.makeText(activity, "无法打开安装权限设置", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("稍后", null)
            .show()
    }

    internal fun showInstallFailed(activity: Activity, message: String) {
        if (!usable(activity)) return
        AlertDialog.Builder(activity)
            .setTitle("更新未完成")
            .setMessage("$message\n\n可以重新检查更新后再试；如安装包已下载，会保留以便重试。")
            .setPositiveButton("好", null)
            .show()
    }

    private fun openUrl(activity: Activity, url: String) {
        if (url.isBlank()) return
        runCatching {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            Toast.makeText(activity, "无法打开浏览器", Toast.LENGTH_LONG).show()
        }
    }

    private fun usable(activity: Activity): Boolean =
        !activity.isFinishing && !activity.isDestroyed

    private fun dp(activity: Activity, value: Int): Int =
        (value * activity.resources.displayMetrics.density).roundToInt()
}
