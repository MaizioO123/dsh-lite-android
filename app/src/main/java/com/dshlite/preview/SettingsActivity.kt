package com.dshlite.preview

import android.app.Activity
import android.app.AlertDialog
import android.app.AppOpsManager
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Minimal runtime operations page: status, start/stop/restart, rebuild runtime
 * (keeping user data), logs, and the battery-optimization shortcut.
 */
class SettingsActivity : Activity() {
    private var darkTheme = false
    private lateinit var statusText: TextView
    private lateinit var versionText: TextView
    private lateinit var batteryText: TextView
    private var approvalText: TextView? = null
    @Volatile private var sandboxProbe: SandboxSupport.Probe? = null
    @Volatile private var sandboxProbing = false
    private lateinit var wakeButton: Button
    private lateinit var controlButton: Button
    private lateinit var scrollView: ScrollView
    private val permissionButtons = LinkedHashMap<String, Button>()
    private var autoRestoreButton: Button? = null
    private var pendingRuntimePermission: String? = null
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
        startSandboxProbe()
        focusPermissionFromIntent(intent)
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
        scrollView = root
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

        val approval = TextView(this).apply {
            text = approvalSummary()
            textSize = 13f
            setTextColor(sub)
            setLineSpacing(0f, 1.25f)
            setPadding(0, dp(12), 0, 0)
        }
        approvalText = approval
        column.addView(approval)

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

        wakeButton = Button(this).apply {
            textSize = 13f
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setOnClickListener { toggleKeepAwake() }
        }
        column.addView(wakeButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })
        val wakeNote = TextView(this).apply {
            text = "保持唤醒会在引擎运行期间持有 PARTIAL_WAKE_LOCK，阻止 CPU 息屏休眠；会增加少量耗电，停止引擎时自动释放。"
            textSize = 12f
            setTextColor(sub)
            setLineSpacing(0f, 1.25f)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        column.addView(wakeNote)
        val guideButton = Button(this).apply {
            text = "后台保活指引"
            setOnClickListener { showKeepAliveGuide() }
        }
        column.addView(guideButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        val autoStartButton = Button(this).apply {
            text = "打开自启动 / 后台管理设置（厂商入口）"
            setOnClickListener { OemSettings.openAutoStart(this@SettingsActivity) }
        }
        column.addView(autoStartButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })
        val appInfoButton = Button(this).apply {
            text = "打开应用信息（允许受限设置 / 权限）"
            setOnClickListener { openAppDetailsSettings() }
        }
        column.addView(appInfoButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })

        val permissionTitle = TextView(this).apply {
            text = "数据权限"
            textSize = 18f
            setTextColor(fg)
            setPadding(0, dp(26), 0, 0)
        }
        column.addView(permissionTitle)
        val permissionNote = TextView(this).apply {
            text = "默认全部关闭；未授权时工具不会返回任何数据。每次调用都会重新检查授权，撤销后立即失效。通过工具读取的数据会随对话发送给模型提供方。"
            textSize = 12f
            setTextColor(sub)
            setLineSpacing(0f, 1.25f)
            setPadding(0, dp(6), 0, dp(6))
        }
        column.addView(permissionNote)
        for (item in DataPermissions.items) {
            val button = Button(this).apply {
                text = "${item.label}：${DataPermissions.statusLabel(this@SettingsActivity, item.key)}"
                textSize = 13f
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setOnClickListener { onPermissionClicked(item) }
            }
            column.addView(button, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            })
            permissionButtons[item.key] = button
        }
        val restoreButton = Button(this).apply {
            textSize = 13f
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setOnClickListener { onAutoRestoreClicked() }
        }
        column.addView(restoreButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })
        autoRestoreButton = restoreButton
        val diagnosticsButton = Button(this).apply {
            text = "无障碍诊断（始终可用）"
            textSize = 13f
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setOnClickListener { showAccessibilityDiagnostics() }
        }
        column.addView(diagnosticsButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })

        val controlTitle = TextView(this).apply {
            text = "手机操控"
            textSize = 18f
            setTextColor(fg)
            setPadding(0, dp(26), 0, 0)
        }
        column.addView(controlTitle)
        val controlNote = TextView(this).apply {
            text = "总开关默认关闭。读取界面（ui_dump / current_app）只需“屏幕读取（无障碍）”；截图、点击、滑动、输入和打开应用需要总开关，并且每次都会在手机上弹窗确认。敏感界面（系统设置、权限/安装、支付/银行/验证码等）会被拦截；所有调用写入本地审计日志。"
            textSize = 12f
            setTextColor(sub)
            setLineSpacing(0f, 1.25f)
            setPadding(0, dp(6), 0, dp(6))
        }
        column.addView(controlNote)
        controlButton = Button(this).apply {
            textSize = 13f
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setOnClickListener { toggleControl() }
        }
        column.addView(controlButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })
        val auditButton = Button(this).apply {
            text = "查看操控审计日志"
            setOnClickListener { showControlLogDialog() }
        }
        column.addView(auditButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })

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
                append("ABI：").append(json.optString("abi", "?")).append('\n')
                append("用户数据：userdata/（dsh + workspace，独立于运行时）")
            }
        } catch (_: Exception) {
            "运行时信息读取失败"
        }
    }

    private fun refreshState() {
        val phase = when (EngineState.phase) {
            "running" -> "运行中" + if (EngineState.port > 0) "（端口 ${EngineState.port}）" else ""
            "starting" -> EngineState.status.ifEmpty { "正在启动" }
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
        val keepAwake = getSharedPreferences(DataPermissions.PREFS, MODE_PRIVATE)
            .getBoolean(DshService.PREF_KEEP_AWAKE, true)
        wakeButton.text = "保持唤醒（运行期间）：${if (keepAwake) "已开启（点击关闭）" else "已关闭（点击开启）"}"
        val control = ControlGuard.isEnabled()
        controlButton.text = "手机操控总开关：" + when {
            control && Settings.canDrawOverlays(this) -> "已开启（点击关闭）"
            control -> "已开启，但缺少悬浮确认窗（点击关闭）"
            else -> "已关闭（点击开启）"
        }
        for ((key, button) in permissionButtons) {
            val item = DataPermissions.item(key) ?: continue
            val newText = "${item.label}：${DataPermissions.statusLabel(this, key)}"
            if (button.text.toString() != newText) button.text = newText
        }
        approvalText?.text = approvalSummary()
        autoRestoreButton?.text = autoRestoreLabel()
    }

    private fun autoRestoreLabel(): String {
        val wanted = AccessibilityKeeper.wanted(this)
        val granted = AccessibilityKeeper.granted(this)
        return when {
            !wanted && granted -> "自动恢复无障碍：已关闭（点击开启；额外权限已授予）"
            !wanted -> "自动恢复无障碍：未开启（点击配置）"
            !granted -> "自动恢复无障碍：已开启，但缺少系统设置权限（点击授权）"
            else -> "自动恢复无障碍：已开启（点击管理）"
        }
    }

    private fun onAutoRestoreClicked() {
        val wanted = AccessibilityKeeper.wanted(this)
        if (wanted) {
            if (!AccessibilityKeeper.granted(this)) {
                showAutoRestoreGrantDialog()
                return
            }
            AlertDialog.Builder(this)
                .setTitle("自动恢复无障碍：已开启")
                .setMessage(
                    "系统把 DSH Lite 的无障碍服务从设置里移除，或服务留在列表里超过 10 秒没有连接时，" +
                        "DSH Lite 会自动写回并尝试重新绑定。\n\n" +
                        "注意：开启后，你在系统设置里手动关闭“屏幕读取（无障碍）”也会被自动重新打开；" +
                        "要停用请在这里关闭。强制停止 DSH Lite 后，需要重新打开 DSH Lite 才会恢复。\n\n" +
                        "这与 DSH Go 的“自动恢复无障碍”原理相同，需要 WRITE_SECURE_SETTINGS 权限。"
                )
                .setPositiveButton("关闭自动恢复") { _, _ ->
                    AccessibilityKeeper.setWanted(this, false)
                    Toast.makeText(this, "已关闭自动恢复", Toast.LENGTH_SHORT).show()
                    refreshState()
                }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        if (!AccessibilityKeeper.granted(this)) {
            showAutoRestoreGrantDialog()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("开启自动恢复无障碍")
            .setMessage(
                "系统移除 DSH Lite 的无障碍服务或服务长时间未连接时，会自动把它写回系统设置并重新绑定。\n\n" +
                    "开启后，你在系统设置里手动关闭“屏幕读取（无障碍）”也会被自动重新打开；" +
                    "要停用请回到这里关闭。强制停止 DSH Lite 后，需要重新打开 DSH Lite 才会恢复。\n\n" +
                    "原理与 DSH Go 的“自动恢复无障碍”相同。"
            )
            .setPositiveButton("开启") { _, _ ->
                AccessibilityKeeper.setWanted(this, true)
                AccessibilityKeeper.checkInBackground(this)
                Toast.makeText(this, "已开启自动恢复", Toast.LENGTH_SHORT).show()
                refreshState()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showAutoRestoreGrantDialog() {
        val command = "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS"
        val shizuku = if (ShizukuGrant.isRunning()) "运行中" else "未检测到运行中的 Shizuku"
        AlertDialog.Builder(this)
            .setTitle("自动恢复需要额外授权")
            .setMessage(
                "自动恢复需要使用 WRITE_SECURE_SETTINGS（修改系统设置）权限，普通弹窗无法授予，需要一次性授权：" +
                    "\n\n通过 Shizuku（当前：$shizuku）：点“通过 Shizuku 授予”，按提示允许后会自动授予并开启。" +
                    "\n\n或者连接电脑执行一次：\n$command" +
                    "\n\n授予后回到本页，再点“自动恢复无障碍”即可开启。开启后，系统设置里关闭无障碍会被自动重新打开；" +
                    "要停用请回本页关闭；被强制停止后需要重新打开 DSH Lite。"
            )
            .setPositiveButton("复制命令") { _, _ -> copyCommand(command) }
            .setNeutralButton("通过 Shizuku 授予") { _, _ -> grantViaShizuku() }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun grantViaShizuku() {
        if (!ShizukuGrant.isRunning()) {
            Toast.makeText(this, "未检测到 Shizuku 服务；请先启动 Shizuku，或使用 ADB 命令", Toast.LENGTH_LONG).show()
            return
        }
        ShizukuGrant.grant(this) { ok, message ->
            if (isFinishing || isDestroyed) return@grant
            if (ok) {
                AccessibilityKeeper.setWanted(this, true)
                AccessibilityKeeper.checkInBackground(this)
            }
            Toast.makeText(
                this,
                if (ok) "已通过 Shizuku 授予权限，并开启自动恢复" else message,
                Toast.LENGTH_LONG,
            ).show()
            refreshState()
        }
    }

    private fun copyCommand(command: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("ADB command", command))
        Toast.makeText(this, "ADB 命令已复制", Toast.LENGTH_SHORT).show()
    }

    private fun approvalSummary(): String {
        val base = "工具审批：已开启（新会话默认询问）"
        val probe = sandboxProbe
        return when {
            probe == null -> "$base\n沙盒隔离：检测中…"
            probe.available ->
                "$base\n沙盒隔离：可用（Landlock）；新会话默认 workspace-write（bash 仅可写工作区与 /tmp）"
            else ->
                "$base\n沙盒隔离：不可用（当前系统内核不支持或被系统策略禁止）；工具以完全访问模式运行"
        }
    }

    private fun startSandboxProbe() {
        if (sandboxProbing || sandboxProbe != null) return
        sandboxProbing = true
        Thread {
            val result = if (RuntimeInstaller.isReady(this@SettingsActivity)) {
                SandboxSupport.probe(this@SettingsActivity)
            } else {
                SandboxSupport.Probe(false, "runtime not ready")
            }
            sandboxProbe = result
            sandboxProbing = false
            runOnUiThread { refreshState() }
        }.apply {
            isDaemon = true
            name = "sandbox-probe"
        }.start()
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
            .setMessage("将重新解压内置运行时（约 1.3 GB），期间会停止 DSH 引擎。\n\nDSH 的会话、设置、登录凭据和 /root/workspace 保存在独立的用户数据目录中，重建运行时不会动它们。\n\n继续吗？")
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
            try {
                // Safety net for upgrades from the old layout: move user data out
                // of the runtime rootfs before replacing it.
                UserData.ensureMigrated(this)
                RuntimeInstaller.extractIfNeeded(this, { count ->
                    EngineState.status = "正在重建运行时… 已处理 $count 个文件"
                }, force = true)
                UserData.ensureMigrated(this)
                EngineState.phase = "stopped"
                EngineState.status = "运行时已重建"
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    rebuilding = false
                    Toast.makeText(this, "运行时已重建，用户数据保留，正在启动引擎…", Toast.LENGTH_SHORT).show()
                    sendAction(DshService.ACTION_START)
                }
            } catch (e: Throwable) {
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

    private fun toggleKeepAwake() {
        val prefs = getSharedPreferences(DataPermissions.PREFS, MODE_PRIVATE)
        val newValue = !prefs.getBoolean(DshService.PREF_KEEP_AWAKE, true)
        prefs.edit().putBoolean(DshService.PREF_KEEP_AWAKE, newValue).apply()
        if (EngineState.phase == "running" || EngineState.phase == "starting") {
            sendAction(DshService.ACTION_SYNC_WAKE)
        }
        refreshState()
        Toast.makeText(
            this,
            if (newValue) "已开启保持唤醒：CPU 不会因息屏休眠，耗电会有所增加"
            else "已关闭保持唤醒",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun showKeepAliveGuide() {
        val manufacturer = Build.MANUFACTURER.lowercase(Locale.ROOT)
        val vendor = when {
            manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco") ->
                "小米 / Redmi / POCO：设置 → 应用设置 → 应用管理 → DSH Lite → 允许自启动 / 后台运行；最近任务下拉锁定；省电策略设为“无限制”。"
            manufacturer.contains("huawei") || manufacturer.contains("honor") ->
                "华为 / 荣耀：设置 → 应用 → 应用启动管理 → DSH Lite → 关闭自动管理，允许自启动、关联启动、后台活动；最近任务锁定。"
            manufacturer.contains("oppo") || manufacturer.contains("oneplus") || manufacturer.contains("realme") ->
                "OPPO / 一加 / realme：设置 → 应用管理 → DSH Lite → 耗电管理 / 允许后台运行 / 自启动；最近任务锁定。"
            manufacturer.contains("vivo") || manufacturer.contains("iqoo") ->
                "vivo / iQOO：设置 → 应用与权限 → 权限管理 → 自启动 / 后台运行允许；电池 → 后台耗电管理 → 允许后台高耗电；最近任务锁定。若无障碍开关仍被系统自动关闭，可能是被后台清理或系统安全/限制名单拦截。"
            manufacturer.contains("samsung") ->
                "三星：设置 → 应用程序 → DSH Lite → 电池 → 不受限制；关闭“休眠应用”。"
            else ->
                "在系统设置中为 DSH Lite 开启自启动、允许后台运行，并在电池优化中设为“不受限制”；在最近任务中锁定 DSH Lite。"
        }
        val message = "不同厂商 ROM 的后台策略不同，建议：\n\n" +
            "1. 在 DSH Lite 设置中点击“电池优化设置”并忽略电池优化。\n" +
            "2. 允许通知（用于前台服务通知与授权提醒）。\n" +
            "3. 保持唤醒默认开启，运行期间持有 PARTIAL_WAKE_LOCK。\n" +
            "4. 允许自启动 / 后台运行，并在最近任务中锁定。\n\n" +
            "$vendor\n\n" +
            "说明：Android 没有标准的“自启动权限”可以被 App 声明或弹窗申请；自启动、后台高耗电等是厂商系统里的手动开关。请用设置页的“打开自启动 / 后台管理设置”快捷入口（不同 ROM 页面不同，打不开会跳到应用信息）。\n\n" +
            "注意：具体选项因系统版本和 ROM 而异；即使全部设置完成，系统仍可能回收进程。"
        AlertDialog.Builder(this)
            .setTitle("后台保活指引（${Build.MANUFACTURER}）")
            .setMessage(message)
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun toggleControl() {
        if (ControlGuard.isEnabled()) {
            ControlGuard.setEnabled(this, false)
            refreshState()
            Toast.makeText(this, "已关闭手机操控总开关", Toast.LENGTH_SHORT).show()
            return
        }
        val missing = ArrayList<String>()
        if (!DshAccessibilityService.isEnabled(this)) missing += "屏幕读取（无障碍）"
        if (!Settings.canDrawOverlays(this)) missing += "悬浮确认窗（显示在其他应用上层）"
        if (missing.isNotEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("开启前需要先授权")
                .setMessage("请在“数据权限”中先开启：\n\n" + missing.joinToString("\n") { "· $it" } + "\n\n授权后再回来打开总开关。")
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("开启手机操控总开关")
            .setMessage("开启后，DSH 的模型可以请求读取当前屏幕、截图，并执行点击、滑动、输入文本、返回/桌面按键和打开应用。\n\n· 每次截图或动作都会在手机上弹出原生确认框，由你选择“允许本次”或“拒绝”\n· 支付/密码/验证码等敏感界面会被拦截\n· 系统设置、权限/安装、银行/支付/验证器等应用会被拦截\n· 不允许操控 DSH Lite 自身界面\n· 所有调用写入本地审计日志\n\n关闭 App 进程后总开关会自动复位为关闭。确定开启？")
            .setPositiveButton("开启") { _, _ ->
                ControlGuard.setEnabled(this, true)
                refreshState()
                Toast.makeText(this, "手机操控已开启；每次动作都会弹窗确认", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showControlLogDialog() {
        val file = File(File(filesDir, "logs"), "control.log")
        val text = if (file.isFile) runCatching { file.readText().takeLast(12000) }.getOrDefault("") else ""
        AlertDialog.Builder(this)
            .setTitle("操控审计日志")
            .setMessage(text.ifBlank { "（暂无操控记录）" })
            .setPositiveButton("关闭", null)
            .setNeutralButton("复制") { _, _ -> copyLog(text) }
            .setNegativeButton("分享") { _, _ -> shareLog(text) }
            .show()
    }

    // ---- data permissions ----

    private fun onPermissionClicked(item: DataPermissions.Item) {
        when (item.key) {
            DataPermissions.KEY_CLIPBOARD -> AlertDialog.Builder(this)
                .setTitle(item.label)
                .setMessage(item.what + "\n\n" + item.explanation)
                .setPositiveButton("知道了", null)
                .show()
            DataPermissions.KEY_NOTIFICATIONS ->
                handleSpecialAccess(item, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            DataPermissions.KEY_USAGE ->
                handleSpecialAccess(item, Settings.ACTION_USAGE_ACCESS_SETTINGS)
            DataPermissions.KEY_SHARED_FILES -> handleSharedFiles(item)
            DataPermissions.KEY_ACCESSIBILITY -> handleAccessibility(item)
            DataPermissions.KEY_OVERLAY -> handleOverlayPermission(item)
            else -> handleRuntimePermission(item)
        }
    }

    private fun handleOverlayPermission(item: DataPermissions.Item) {
        if (DataPermissions.isGranted(this, item.key)) {
            AlertDialog.Builder(this)
                .setTitle("${item.label}：已开启")
                .setMessage("如需关闭，可在接下来的系统页面中撤销。")
                .setPositiveButton("打开系统设置") { _, _ -> openOverlaySettings() }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("开启「${item.label}」")
            .setMessage(item.explanation)
            .setPositiveButton("去开启") { _, _ -> openOverlaySettings() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun handleAccessibility(item: DataPermissions.Item) {
        val granted = DataPermissions.isGranted(this, item.key)
        val connected = DshAccessibilityService.isConnected()
        if (!granted) {
            AlertDialog.Builder(this)
                .setTitle("开启「${item.label}」")
                .setMessage(item.explanation +
                    "\n\n提示：Android 13+ 侧载安装如果无障碍开关是灰色的或被自动弹回，请到 应用信息 → 右上角菜单 → 允许受限设置。\n" +
                    "vivo/iQOO：还需允许自启动、允许后台高耗电、忽略电池优化，并在最近任务锁定。")
                .setPositiveButton("去开启") { _, _ -> openSystemSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
                .setNeutralButton("打开应用信息") { _, _ -> openAppDetailsSettings() }
                .setNegativeButton("诊断") { _, _ -> showAccessibilityDiagnostics() }
                .show()
            return
        }
        if (!connected) {
            AlertDialog.Builder(this)
                .setTitle("无障碍已启用，但服务未连接")
                .setMessage("系统设置里已列出服务，但它尚未连接到 App。可能原因：\n\n" +
                    "· 系统刚开启还在绑定，稍等几秒再看\n" +
                    "· 服务被 ROM 后台清理（vivo/iQOO 常见）\n" +
                    "· 无障碍服务被厂商安全策略/限制名单拦截\n\n" +
                    "建议：在系统无障碍设置里关闭再开启一次；允许自启动 / 后台高耗电 / 忽略电池优化并锁定最近任务；查看诊断日志确认是否连接过。")
                .setPositiveButton("打开无障碍设置") { _, _ -> openSystemSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
                .setNeutralButton("自启动/后台设置") { _, _ -> OemSettings.openAutoStart(this) }
                .setNegativeButton("诊断") { _, _ -> showAccessibilityDiagnostics() }
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("${item.label}：已连接")
            .setMessage(
                "无障碍服务已连接，可返回测试 current_app / ui_dump。\n\n" +
                    "如之后出现自动关闭，请检查自启动、后台高耗电与电池优化设置。\n\n" +
                    "也可在本页下方开启“自动恢复无障碍”（需要一次性授予 WRITE_SECURE_SETTINGS，可通过 Shizuku 或 ADB），" +
                    "系统移除后会写回并在打开 App 时自动重绑。"
            )
            .setPositiveButton("打开无障碍设置") { _, _ -> openSystemSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
            .setNeutralButton("自启动/后台设置") { _, _ -> OemSettings.openAutoStart(this) }
            .setNegativeButton("诊断") { _, _ -> showAccessibilityDiagnostics() }
            .show()
    }

    private fun accessibilityDiagnosticsText(): String {
        val enabledList = Settings.Secure.getString(contentResolver, "enabled_accessibility_services") ?: "(null)"
        val enabledFlag = Settings.Secure.getInt(contentResolver, "accessibility_enabled", 0)
        val am = getSystemService(AccessibilityManager::class.java)
        val log = File(File(filesDir, "logs"), "accessibility.log")
        val tail = if (log.isFile) runCatching { log.readText().takeLast(4000) }.getOrDefault("") else ""
        return buildString {
            append("系统 accessibility_enabled：$enabledFlag\n")
            append("系统 enabled_accessibility_services：$enabledList\n")
            append("DSH 服务是否在系统列表中（兼容全/短格式）：${DshAccessibilityService.inSettingsList(this@SettingsActivity)}\n")
            append("AccessibilityManager 已启用列表包含本服务：${DshAccessibilityService.reportedByManager(this@SettingsActivity)}\n")
            append("DSH 服务是否已连接：${DshAccessibilityService.isConnected()}\n")
            append("综合判断是否已启用：${DshAccessibilityService.isEnabled(this@SettingsActivity)}\n")
            append("AccessibilityManager.isEnabled：${am?.isEnabled == true}\n")
            val managerIds = runCatching {
                am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                    ?.joinToString("; ") { it.id ?: "?" } ?: ""
            }.getOrDefault("")
            append("AccessibilityManager 已启用服务：${managerIds.ifBlank { "(空)" }}\n")
            append("App 版本：${runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"}\n")
            val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            append("构建类型：${if (debuggable) "debug（可调试）" else "release（不可调试）"}\n")
            append("受限设置状态：${restrictedSettingsLabel()}\n")
            append("设备：${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n\n")
            append("accessibility.log 末尾：\n")
            append(tail.ifBlank { "（暂无日志）" })
        }
    }

    private fun restrictedSettingsLabel(): String {
        if (Build.VERSION.SDK_INT < 33) return "不适用（Android 13 以下）"
        val ops = getSystemService(AppOpsManager::class.java) ?: return "无法读取（无 AppOps）"
        fun read(block: () -> Int): Int? = runCatching(block).getOrNull()
        val mode = read {
            ops.unsafeCheckOpRawNoThrow("android:access_restricted_settings", Process.myUid(), packageName)
        } ?: read {
            ops.unsafeCheckOpRawNoThrow("access_restricted_settings", Process.myUid(), packageName)
        } ?: read {
            ops.unsafeCheckOpNoThrow("android:access_restricted_settings", Process.myUid(), packageName)
        } ?: read {
            ops.unsafeCheckOpNoThrow("ACCESS_RESTRICTED_SETTINGS", Process.myUid(), packageName)
        }
        val source = runCatching {
            packageManager.getInstallSourceInfo(packageName).packageSource
        }.getOrNull()
        val sourceText = when (source) {
            1 -> "1(其他来源)"
            2 -> "2(应用商店)"
            3 -> "3(本地文件)"
            4 -> "4(下载文件/侧载)"
            else -> source?.toString() ?: "?"
        }
        val state = when (mode) {
            AppOpsManager.MODE_ALLOWED -> "已允许（不再受限）"
            AppOpsManager.MODE_ERRORED -> "受限（需点一次无障碍开关触发提示，再到应用信息⋮允许受限设置）"
            AppOpsManager.MODE_IGNORED -> "已确认受限提示（需到应用信息⋮允许受限设置）"
            AppOpsManager.MODE_DEFAULT -> "由安装来源决定（本地/下载来源需允许受限设置）"
            else -> "未知（mode=$mode）"
        }
        val hint = if (source == 3 || source == 4) "（侧载/下载来源：默认需要允许受限设置）" else ""
        return "$state / packageSource=$sourceText$hint" +
            if (mode == null) " / AppOps 读取失败（无权限；请手动在应用信息⋮检查“允许受限设置”）" else ""
    }

    private fun showAccessibilityDiagnostics() {
        val text = accessibilityDiagnosticsText()
        AlertDialog.Builder(this)
            .setTitle("无障碍诊断")
            .setMessage(text)
            .setPositiveButton("关闭", null)
            .setNeutralButton("复制") { _, _ -> copyLog(text) }
            .setNegativeButton("刷新") { _, _ -> showAccessibilityDiagnostics() }
            .show()
    }

    private fun openOverlaySettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }.onFailure { Toast.makeText(this, "无法打开悬浮窗权限设置", Toast.LENGTH_SHORT).show() }
    }

    private fun handleRuntimePermission(item: DataPermissions.Item) {
        if (DataPermissions.isGranted(this, item.key)) {
            if (item.key == DataPermissions.KEY_APP_NOTIFICATIONS) {
                AlertDialog.Builder(this)
                    .setTitle("${item.label}：已开启")
                    .setMessage("如需关闭提醒通知，可在接下来的系统通知设置中操作。")
                    .setPositiveButton("打开应用通知设置") { _, _ -> openAppNotificationSettings() }
                    .setNegativeButton("取消", null)
                    .show()
                return
            }
            AlertDialog.Builder(this)
                .setTitle("${item.label}：已授权")
                .setMessage("如需撤销，请在系统应用权限设置中关闭该权限。撤销后工具会立即无法读取相应数据。")
                .setPositiveButton("打开应用设置") { _, _ -> openAppDetailsSettings() }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        if (item.key == DataPermissions.KEY_APP_NOTIFICATIONS) {
            AlertDialog.Builder(this)
                .setTitle("开启应用通知")
                .setMessage("请允许 DSH Lite 发送通知：工具因缺少授权无法读取数据时会发一条本地提醒，同时显示引擎的前台服务通知。\n\n在接下来的系统页面中打开“All DSH Lite notifications”（或“允许通知”）。\n\n如果开关是灰色的，请到 应用信息 → 右上角菜单 → 允许受限设置 后再试。")
                .setPositiveButton("打开通知设置") { _, _ -> openAppNotificationSettings() }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("授权「${item.label}」")
            .setMessage(item.explanation)
            .setPositiveButton("继续授权") { _, _ ->
                pendingRuntimePermission = item.key
                requestPermissions(item.permissions.toTypedArray(), REQUEST_RUNTIME_PERMISSION)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun handleSpecialAccess(item: DataPermissions.Item, action: String) {
        val granted = DataPermissions.isGranted(this, item.key)
        val extra = when (item.key) {
            DataPermissions.KEY_NOTIFICATIONS ->
                "\n\n提示：Android 13+ 上，侧载安装的 App 如果系统设置里的开关是灰色的，需要先到 应用信息 → 右上角菜单 → 允许受限设置，再回来开启。"
            DataPermissions.KEY_ACCESSIBILITY ->
                "\n\n提示：Android 13+ 上，侧载安装的 App 如果无障碍列表里的开关是灰色的，需要先到 应用信息 → 右上角菜单 → 允许受限设置，再回来开启。"
            else -> ""
        }
        if (granted) {
            AlertDialog.Builder(this)
                .setTitle("${item.label}：已开启")
                .setMessage("如需关闭或重新设置，请在接下来的系统页面中操作。")
                .setPositiveButton("打开系统设置") { _, _ -> openSystemSettings(action) }
                .setNegativeButton("取消", null)
                .show()
        } else {
            AlertDialog.Builder(this)
                .setTitle("开启「${item.label}」")
                .setMessage(item.explanation + extra)
                .setPositiveButton("去开启") { _, _ -> openSystemSettings(action) }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private fun openSystemSettings(action: String) {
        runCatching { startActivity(Intent(action)) }
            .onFailure { Toast.makeText(this, "无法打开系统设置页", Toast.LENGTH_SHORT).show() }
    }

    private fun openAppDetailsSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }.onFailure { Toast.makeText(this, "无法打开应用设置", Toast.LENGTH_SHORT).show() }
    }

    private fun openAppNotificationSettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            startActivity(intent)
        }.onFailure { Toast.makeText(this, "无法打开应用通知设置", Toast.LENGTH_SHORT).show() }
    }

    private fun handleSharedFiles(item: DataPermissions.Item) {
        val uri = SharedFiles.treeUri(this)
        if (uri == null) {
            AlertDialog.Builder(this)
                .setTitle("选择可读目录")
                .setMessage(item.explanation)
                .setPositiveButton("选择目录") { _, _ -> openTreePicker() }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        val name = SharedFiles.displayName(this) ?: uri.toString()
        AlertDialog.Builder(this)
            .setTitle("共享文件目录：$name")
            .setMessage("工具只能读取该目录内的文件（只读），不能写入、删除或修改。你可以更换目录或清除授权。")
            .setPositiveButton("更换目录") { _, _ -> openTreePicker() }
            .setNeutralButton("清除授权") { _, _ ->
                SharedFiles.clearTree(this)
                refreshState()
                Toast.makeText(this, "已清除目录授权", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun openTreePicker() {
        try {
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                ),
                REQUEST_OPEN_TREE,
            )
        } catch (_: Exception) {
            Toast.makeText(this, "无法打开目录选择器", Toast.LENGTH_SHORT).show()
        }
    }

    private fun focusPermissionFromIntent(intent: Intent?) {
        val key = intent?.getStringExtra(EXTRA_FOCUS_PERMISSION) ?: return
        intent.removeExtra(EXTRA_FOCUS_PERMISSION)
        val button = permissionButtons[key] ?: return
        scrollView.post {
            if (isFinishing) return@post
            scrollView.smoothScrollTo(0, (button.top - dp(80)).coerceAtLeast(0))
        }
        val accent = if (darkTheme) Color.parseColor("#B39DDB") else Color.parseColor("#6750A4")
        button.setTextColor(accent)
        handler.postDelayed({
            if (!isFinishing) button.setTextColor(if (darkTheme) DARK_TEXT else LIGHT_TEXT)
        }, 2500)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        focusPermissionFromIntent(intent)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_RUNTIME_PERMISSION) return
        val key = pendingRuntimePermission
        pendingRuntimePermission = null
        val item = key?.let { DataPermissions.item(it) }
        val granted = if (item != null) {
            DataPermissions.isGranted(this, item.key)
        } else {
            grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        }
        val label = item?.label ?: "权限"
        if (granted) {
            Toast.makeText(this, "已授权「$label」", Toast.LENGTH_SHORT).show()
        } else {
            val permanentlyDenied = permissions.indices.any { i ->
                grantResults.getOrNull(i) != PackageManager.PERMISSION_GRANTED &&
                    !shouldShowRequestPermissionRationale(permissions[i])
            }
            Toast.makeText(
                this,
                if (permanentlyDenied) "未授权。系统不再弹出授权框，可点击该项后选择“打开应用设置”手动开启"
                else "未授权，工具将无法读取该数据",
                Toast.LENGTH_LONG,
            ).show()
        }
        refreshState()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_OPEN_TREE || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val ok = SharedFiles.setTree(this, uri)
        Toast.makeText(
            this,
            if (ok) "已选择目录：${SharedFiles.displayName(this) ?: uri.lastPathSegment}" else "无法持久化目录授权",
            Toast.LENGTH_SHORT,
        ).show()
        refreshState()
    }

    override fun onResume() {
        super.onResume()
        AccessibilityKeeper.checkInBackground(this)
        handler.removeCallbacks(refreshRunnable)
        handler.post(refreshRunnable)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshRunnable)
        super.onPause()
    }

    companion object {
        const val EXTRA_FOCUS_PERMISSION = "focus_permission"
        private const val REQUEST_RUNTIME_PERMISSION = 1001
        private const val REQUEST_OPEN_TREE = 1002
        private val DARK_BG = Color.parseColor("#111318")
        private val DARK_TEXT = Color.parseColor("#E6E8EC")
        private val DARK_SUBTEXT = Color.parseColor("#A0A8B5")
        private val LIGHT_BG = Color.WHITE
        private val LIGHT_TEXT = Color.BLACK
        private val LIGHT_SUBTEXT = Color.parseColor("#444444")
    }
}
