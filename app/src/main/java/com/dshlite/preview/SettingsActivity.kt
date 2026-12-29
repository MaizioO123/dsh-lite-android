package com.dshlite.preview

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File

/**
 * Minimal runtime operations page: status, start/stop/restart, rebuild runtime
 * (keeping user data), logs, and the battery-optimization shortcut.
 */
class SettingsActivity : Activity() {
    private var darkTheme = false
    private lateinit var statusText: TextView
    private lateinit var versionText: TextView
    private lateinit var batteryText: TextView
    private var rebuilding = false
    private var waitingForRestart = false
    private val handler = Handler(Looper.getMainLooper())

    private val refreshRunnable = object : Runnable {
        override fun run() {
            refreshState()
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        darkTheme = StartupTheme.isDark(this)
        setTheme(if (darkTheme) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(savedInstanceState)
        applyWindowTheme()
        buildUi()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun applyWindowTheme() {
        val bg = if (darkTheme) DARK_BG else LIGHT_BG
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
        val bg = if (darkTheme) DARK_BG else LIGHT_BG
        val fg = if (darkTheme) DARK_TEXT else LIGHT_TEXT
        val sub = if (darkTheme) DARK_SUBTEXT else LIGHT_SUBTEXT

        val root = ScrollView(this).apply { setBackgroundColor(bg) }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(32))
            setBackgroundColor(bg)
        }
        root.addView(column, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val title = TextView(this).apply {
            text = "DSH Lite 设置"
            textSize = 24f
            setTextColor(fg)
        }
        column.addView(title)

        statusText = TextView(this).apply {
            text = "状态：读取中…"
            textSize = 16f
            setTextColor(fg)
            setPadding(0, dp(18), 0, 0)
        }
        column.addView(statusText)

        versionText = TextView(this).apply {
            text = readRuntimeInfo()
            textSize = 14f
            setTextColor(sub)
            setLineSpacing(0f, 1.25f)
            setPadding(0, dp(12), 0, 0)
        }
        column.addView(versionText)

        val approvalText = TextView(this).apply {
            text = "工具审批：已开启（新会话默认询问）\n沙箱隔离：暂缓启用（工具以完全访问模式在 PRoot 内运行）"
            textSize = 13f
            setTextColor(sub)
            setLineSpacing(0f, 1.25f)
            setPadding(0, dp(12), 0, 0)
        }
        column.addView(approvalText)

        batteryText = TextView(this).apply {
            text = "电池优化：读取中…"
            textSize = 14f
            setTextColor(sub)
            setPadding(0, dp(12), 0, 0)
        }
        column.addView(batteryText)

        val controlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, 0)
        }
        column.addView(controlRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val startButton = Button(this).apply {
            text = "启动"
            setOnClickListener { startEngine() }
        }
        controlRow.addView(startButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val stopButton = Button(this).apply {
            text = "停止"
            setOnClickListener { stopEngine() }
        }
        controlRow.addView(stopButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val restartButton = Button(this).apply {
            text = "重启"
            setOnClickListener { restartEngine() }
        }
        controlRow.addView(restartButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val rebuildButton = Button(this).apply {
            text = "重建运行时（保留用户数据）"
            setOnClickListener { confirmRebuild() }
        }
        column.addView(rebuildButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

        val logButton = Button(this).apply {
            text = "查看 / 复制 / 分享日志"
            setOnClickListener { showLogDialog() }
        }
        column.addView(logButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val batteryButton = Button(this).apply {
            text = "电池优化设置"
            setOnClickListener { openBatterySettings() }
        }
        column.addView(batteryButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val backButton = Button(this).apply {
            text = "返回"
            setOnClickListener { finish() }
        }
        column.addView(backButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })

        setContentView(root)
        refreshState()
    }

    private fun readRuntimeInfo(): String {
        return try {
            val json = JSONObject(assets.open("runtime/manifest.json").bufferedReader().use { it.readText() })
            val appVersion = runCatching {
                packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
            }.getOrDefault("?")
            buildString {
                append("App：DSH Lite ").append(appVersion).append('\n')
                append("DSH：").append(json.optString("dshVersion", "?")).append('\n')
                append("Node：").append(json.optString("nodeVersion", "?")).append('\n')
                append("Ubuntu：").append(json.optString("ubuntuVersion", "?")).append('\n')
                append("PRoot：").append(json.optString("prootVersion", "?")).append('\n')
                append("ABI：").append(json.optString("abi", "?"))
            }
        } catch (_: Exception) {
            "运行时信息读取失败"
        }
    }

    private fun refreshState() {
        val phase = when (EngineState.phase) {
            "running" -> "运行中" + if (EngineState.port > 0) "（端口 ${EngineState.port}）" else ""
            "starting" -> "正在启动"
            "installing" -> EngineState.status.ifEmpty { "正在准备运行时…" }
            "error" -> "启动失败：${EngineState.error ?: "未知错误"}"
            "stopped" -> "已停止"
            else -> "未运行"
        }
        statusText.text = "状态：$phase"
        val pm = getSystemService(PowerManager::class.java)
        val ignoring = pm?.isIgnoringBatteryOptimizations(packageName) == true
        batteryText.text = if (ignoring) {
            "电池优化：已忽略（后台更稳定）"
        } else {
            "电池优化：未忽略（系统可能限制后台运行）"
        }
    }

    private fun sendAction(action: String) {
        val intent = Intent(this, DshService::class.java).setAction(action)
        if (action == DshService.ACTION_START && Build.VERSION.SDK_INT >= 26) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun startEngine() {
        if (rebuilding) return
        if (EngineState.phase == "running" || EngineState.phase == "starting" || EngineState.phase == "installing") {
            Toast.makeText(this, "引擎正在运行或启动中", Toast.LENGTH_SHORT).show()
            return
        }
        if (!RuntimeInstaller.isReady(this)) {
            Toast.makeText(this, "运行时尚未准备好，请先重建运行时", Toast.LENGTH_SHORT).show()
            return
        }
        sendAction(DshService.ACTION_START)
    }

    private fun stopEngine() {
        if (rebuilding) return
        waitingForRestart = false
        sendAction(DshService.ACTION_STOP)
    }

    private fun restartEngine() {
        if (rebuilding || waitingForRestart) return
        if (!RuntimeInstaller.isReady(this)) {
            Toast.makeText(this, "运行时尚未准备好，请先重建运行时", Toast.LENGTH_SHORT).show()
            return
        }
        waitingForRestart = true
        sendAction(DshService.ACTION_STOP)
        waitForStopThenStart(0)
    }

    private fun waitForStopThenStart(attempt: Int) {
        if (!waitingForRestart || isFinishing) return
        if (attempt >= 32) {
            waitingForRestart = false
            Toast.makeText(this, "停止超时，请稍后重试", Toast.LENGTH_SHORT).show()
            return
        }
        if (EngineState.phase == "stopped") {
            waitingForRestart = false
            sendAction(DshService.ACTION_START)
            return
        }
        handler.postDelayed({ waitForStopThenStart(attempt + 1) }, 250)
    }

    private fun confirmRebuild() {
        if (rebuilding) return
        AlertDialog.Builder(this)
            .setTitle("重建运行时")
            .setMessage("将重新解压内置运行时（约 1.3 GB），期间会停止 DSH 引擎。\n\nDSH 的会话、设置、登录凭据和 /root/workspace 会保留；运行时会重新解压。\n\n继续吗？")
            .setPositiveButton("重建") { _, _ -> beginRebuild() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun beginRebuild() {
        if (rebuilding) return
        rebuilding = true
        waitingForRestart = false
        EngineState.phase = "installing"
        EngineState.status = "正在停止引擎以重建运行时…"
        sendAction(DshService.ACTION_STOP)
        waitForStopThenRebuild(0)
    }

    private fun waitForStopThenRebuild(attempt: Int) {
        if (!rebuilding || isFinishing) return
        if (attempt >= 32 || EngineState.phase == "stopped") {
            runRebuildWork()
            return
        }
        handler.postDelayed({ waitForStopThenRebuild(attempt + 1) }, 250)
    }

    private fun runRebuildWork() {
        if (!rebuilding) return
        EngineState.phase = "installing"
        EngineState.status = "正在重建运行时…"
        Thread({
            val rootfs = RuntimeInstaller.rootfsDir(this)
            val backupDir = File(filesDir, "rebuild-backup")
            val backupDsh = File(backupDir, "dsh")
            val backupWorkspace = File(backupDir, "workspace")
            val dshDir = File(rootfs, "root/.dsh")
            val workspaceDir = File(rootfs, "root/workspace")
            try {
                if (backupDir.exists()) backupDir.deleteRecursively()
                backupDir.mkdirs()
                if (dshDir.exists() && !dshDir.renameTo(backupDsh)) {
                    throw IllegalStateException("备份 DSH 用户数据失败")
                }
                if (workspaceDir.exists() && !workspaceDir.renameTo(backupWorkspace)) {
                    throw IllegalStateException("备份 workspace 失败")
                }
                File(rootfs, ".complete").delete()
                RuntimeInstaller.extractIfNeeded(this) { count ->
                    EngineState.status = "正在重建运行时… 已处理 $count 个文件"
                }
                val newDsh = File(rootfs, "root/.dsh")
                val newWorkspace = File(rootfs, "root/workspace")
                if (newDsh.exists()) newDsh.deleteRecursively()
                if (newWorkspace.exists()) newWorkspace.deleteRecursively()
                if (backupDsh.exists() && !backupDsh.renameTo(newDsh)) {
                    throw IllegalStateException("恢复 DSH 用户数据失败")
                }
                if (backupWorkspace.exists() && !backupWorkspace.renameTo(newWorkspace)) {
                    throw IllegalStateException("恢复 workspace 失败")
                }
                newDsh.mkdirs()
                newWorkspace.mkdirs()
                backupDir.deleteRecursively()
                EngineState.phase = "stopped"
                EngineState.status = "运行时已重建"
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    rebuilding = false
                    Toast.makeText(this, "运行时已重建，正在启动引擎…", Toast.LENGTH_SHORT).show()
                    sendAction(DshService.ACTION_START)
                }
            } catch (e: Throwable) {
                runCatching {
                    val root = RuntimeInstaller.rootfsDir(this)
                    if (root.isDirectory) {
                        val targetDsh = File(root, "root/.dsh")
                        val targetWorkspace = File(root, "root/workspace")
                        if (backupDsh.exists()) {
                            if (targetDsh.exists()) targetDsh.deleteRecursively()
                            backupDsh.renameTo(targetDsh)
                        }
                        if (backupWorkspace.exists()) {
                            if (targetWorkspace.exists()) targetWorkspace.deleteRecursively()
                            backupWorkspace.renameTo(targetWorkspace)
                        }
                    }
                }
                EngineState.phase = "error"
                EngineState.error = "重建运行时失败: ${e.message}"
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    rebuilding = false
                    Toast.makeText(this, "重建运行时失败：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }, "runtime-rebuild").start()
    }

    private fun readLog(): String {
        val file = File(File(filesDir, "logs"), "dsh.log")
        if (!file.isFile) return ""
        return runCatching { file.readText().takeLast(12000) }.getOrDefault("")
    }

    private fun showLogDialog() {
        val text = readLog().ifBlank { "（暂无日志）" }
        AlertDialog.Builder(this)
            .setTitle("运行日志")
            .setMessage(text)
            .setPositiveButton("关闭", null)
            .setNeutralButton("复制") { _, _ -> copyLog(text) }
            .setNegativeButton("分享") { _, _ -> shareLog(text) }
            .show()
    }

    private fun copyLog(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("DSH Lite log", text))
        Toast.makeText(this, "日志已复制", Toast.LENGTH_SHORT).show()
    }

    private fun shareLog(text: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        runCatching { startActivity(Intent.createChooser(send, "分享日志")) }
            .onFailure { Toast.makeText(this, "无法打开分享", Toast.LENGTH_SHORT).show() }
    }

    private fun openBatterySettings() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm?.isIgnoringBatteryOptimizations(packageName) == true) {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            return
        }
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                .onFailure { Toast.makeText(this, "无法打开电池优化设置", Toast.LENGTH_SHORT).show() }
        }
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(refreshRunnable)
        handler.post(refreshRunnable)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshRunnable)
        super.onPause()
    }

    companion object {
        private val DARK_BG = Color.parseColor("#111318")
        private val DARK_TEXT = Color.parseColor("#E6E8EC")
        private val DARK_SUBTEXT = Color.parseColor("#A0A8B5")
        private val LIGHT_BG = Color.WHITE
        private val LIGHT_TEXT = Color.BLACK
        private val LIGHT_SUBTEXT = Color.parseColor("#444444")
    }
}
