package com.dshlite.preview

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.StatFs
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Read-only storage breakdown. Nothing on this screen deletes or modifies
 * files; the only action is recomputing the report.
 */
@SuppressLint("SetTextI18n")
class StorageActivity : Activity() {
    private var darkTheme = false
    private lateinit var reportView: TextView
    private lateinit var statusView: TextView
    private lateinit var recomputeButton: Button
    private val requestId = AtomicInteger(0)

    private val bgColor: Int get() = if (darkTheme) Color.parseColor("#111318") else Color.WHITE
    private val fgColor: Int get() = if (darkTheme) Color.parseColor("#E6E8EC") else Color.BLACK
    private val subColor: Int get() = if (darkTheme) Color.parseColor("#A0A8B5") else Color.parseColor("#444444")

    override fun onCreate(savedInstanceState: Bundle?) {
        darkTheme = StartupTheme.isDark(this)
        setTheme(if (darkTheme) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(savedInstanceState)
        applyWindowTheme()
        buildUi()
        recompute()
    }

    override fun onDestroy() {
        requestId.incrementAndGet()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun applyWindowTheme() {
        val bg = bgColor
        window.setBackgroundDrawable(ColorDrawable(bg))
        window.statusBarColor = bg
        window.navigationBarColor = bg
        var flags = window.decorView.systemUiVisibility
        flags = if (darkTheme) {
            flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        } else {
            flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.decorView.systemUiVisibility = flags
    }

    private fun buildUi() {
        val bg = bgColor
        val fg = fgColor
        val sub = subColor
        val root = ScrollView(this).apply { setBackgroundColor(bg) }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(32))
            setBackgroundColor(bg)
        }
        root.addView(column, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        column.addView(TextView(this).apply {
            text = "存储占用"
            textSize = 22f
            setTextColor(fg)
        })
        column.addView(TextView(this).apply {
            text = "只读统计，不会清理或修改任何文件。不跟随符号链接，不访问 /sdcard；不可读条目会跳过。" +
                "当前版本的同目录 .l2s 条目计入所在目录，不在这里单独分析或删除。"
            textSize = 12f
            setTextColor(sub)
            setLineSpacing(0f, 1.25f)
            setPadding(0, dp(8), 0, dp(10))
        })
        recomputeButton = Button(this).apply {
            text = "重新计算"
            setOnClickListener { recompute() }
        }
        column.addView(recomputeButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        statusView = TextView(this).apply {
            text = "正在计算…"
            textSize = 13f
            setTextColor(sub)
            setPadding(0, dp(10), 0, dp(6))
        }
        column.addView(statusView)
        reportView = TextView(this).apply {
            textSize = 14f
            setTextColor(fg)
            setLineSpacing(0f, 1.3f)
        }
        column.addView(reportView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(root)
    }

    private fun recompute() {
        val id = requestId.incrementAndGet()
        recomputeButton.isEnabled = false
        statusView.text = "正在计算…"
        reportView.text = ""
        val appFiles = filesDir
        val appCache = cacheDir
        val appWebView = File(appFiles.parentFile ?: appFiles, "app_webview")
        Thread({
            var report: StorageReport.Report? = null
            var failure: String? = null
            try {
                report = StorageReport.scan(appFiles, appCache, appWebView)
            } catch (e: Throwable) {
                failure = e.message ?: e.javaClass.simpleName
            }
            var free = 0L
            var total = 0L
            try {
                val stat = StatFs(appFiles.absolutePath)
                total = stat.blockCountLong * stat.blockSizeLong
                free = stat.availableBlocksLong * stat.blockSizeLong
            } catch (_: Throwable) {
            }
            val text = report?.let { render(it, free, total) }
            runOnUiThread {
                if (isFinishing || requestId.get() != id) return@runOnUiThread
                recomputeButton.isEnabled = true
                if (text == null) {
                    statusView.text = "计算失败：${failure ?: "未知错误"}"
                } else {
                    statusView.text = "统计完成（只读，未修改任何文件）"
                    reportView.text = text
                }
            }
        }, "dsh-storage-scan").start()
    }

    private fun render(report: StorageReport.Report, free: Long, total: Long): String = buildString {
        fun line(label: String, bytes: Long, note: String? = null) {
            append("· ").append(label).append("：").append(StorageReport.formatBytes(bytes))
            if (!note.isNullOrEmpty()) append("（").append(note).append("）")
            append('\n')
        }
        append("【App 与运行时】\n")
        line("运行时 rootfs", report.rootfs)
        line(
            "运行时旧 / 临时残留",
            report.runtimeLeftovers,
            if (report.leftoverNames.isEmpty()) "无 rootfs.old / rootfs.tmp"
            else report.leftoverNames.joinToString("、")
        )
        line("日志", report.logs)
        line("缓存 / 临时", report.cache)
        if (report.webViewPresent) line("WebView 数据", report.webView)
        append("\n【用户数据（只统计，不清理）】\n")
        line("DSH 配置、会话与凭据", report.dsh)
        line("工作区（含 Inbox 与项目）", report.workspace)
        line("其中项目目录", report.projects)
        line(
            "旧集中式 .l2s 存储",
            report.legacyL2s,
            if (report.legacyL2sPresent) "只统计" else "不存在"
        )
        append("\n【设备空间】\n")
        line("App 私有存储可用", free)
        line("App 私有存储总计", total)
        append("\n说明：项目目录已经包含在工作区数字中；旧集中式 .l2s 只报告，不清理。")
        if (report.unreadable > 0 || report.symlinksSkipped > 0) {
            append("\n已跳过：不可读条目 ").append(report.unreadable)
                .append(" 个，符号链接 ").append(report.symlinksSkipped).append(" 个。")
        }
    }
}
