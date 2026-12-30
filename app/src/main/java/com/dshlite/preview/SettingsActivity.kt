package com.dshlite.preview

import android.annotation.SuppressLint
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
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Minimal runtime operations page: status, start/stop/restart, rebuild runtime
 * (keeping user data), logs, and the battery-optimization shortcut.
 */
@SuppressLint("SetTextI18n")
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
    private var vivoGuideText: TextView? = null
    private var pendingRuntimePermission: String? = null
    private var rebuilding = false
    private var waitingForRestart = false
    private var dataOp: String? = null
    private var dataOpRestart = false
    private var dataOpTemp: File? = null
    private var pendingBackupPassword: String? = null
    private var pendingRuntimePack: File? = null
    private var pendingRuntimeSpec: RuntimeSpec? = null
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

        val importRuntimeButton = Button(this).apply {
            text = "导入运行时更新（ZIP，无需重装 APK）"
            setOnClickListener { chooseRuntimePack() }
        }
        column.addView(importRuntimeButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        val userDataTitle = TextView(this).apply {
            text = "用户数据"
            textSize = 18f
            setTextColor(fg)
            setPadding(0, dp(26), 0, 0)
        }
        column.addView(userDataTitle)
        val userDataNote = TextView(this).apply {
            text = "备份包含 DSH 配置、登录凭据、会话和 /root/workspace；推荐使用口令加密（.dshenc），也可选择明文 ZIP。恢复会替换当前用户数据。操作前会自动停止引擎，完成后按原状态启动。"
            textSize = 12f
            setTextColor(sub)
            setLineSpacing(0f, 1.25f)
            setPadding(0, dp(6), 0, dp(6))
        }
        column.addView(userDataNote)
        val backupButton = Button(this).apply {
            text = "备份用户数据（加密 / ZIP）"
            setOnClickListener { confirmBackup() }
        }
        column.addView(backupButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
        val restoreDataButton = Button(this).apply {
            text = "恢复用户数据（ZIP / 加密备份）"
            setOnClickListener { confirmRestore() }
        }
        column.addView(restoreDataButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        val logButton = Button(this).apply {
            text = "查看 / 复制 / 分享日志"
            setOnClickListener { showLogDialog() }
        }
        column.addView(logButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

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
        if (DeviceHints.shouldShowVivoA11yGuide(Build.MANUFACTURER, Build.VERSION.SDK_INT)) {
            vivoGuideText = TextView(this).apply {
                textSize = 12f
                setTextColor(if (darkTheme) Color.parseColor("#FFB74D") else Color.parseColor("#B45309"))
                setLineSpacing(0f, 1.25f)
                setPadding(dp(4), dp(10), dp(4), dp(4))
            }
            vivoGuideText?.let { column.addView(it) }
            val copyGrantButton = Button(this).apply {
                text = "复制自动恢复授权命令（ADB）"
                textSize = 13f
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setOnClickListener {
                    copyCommand("adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS")
                }
            }
            column.addView(copyGrantButton, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
        }

        val controlTitle = TextView(this).apply {
            text = "手机操控"
            textSize = 18f
            setTextColor(fg)
            setPadding(0, dp(26), 0, 0)
        }
        column.addView(controlTitle)
        val controlNote = TextView(this).apply {
            text = "总开关默认关闭。读取界面（ui_dump / current_app）只需“屏幕读取（无障碍）”；截图、点击、滑动、输入和打开应用需要总开关。默认每次都在手机上弹窗确认，可在“手机操控策略”里按类别调整；敏感界面（系统设置、权限/安装、支付/银行/验证码等）始终拦截。所有调用写入本地审计日志。"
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
        val policyButton = Button(this).apply {
            text = "手机操控策略（应用允许/禁止清单、确认策略）"
            textSize = 13f
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setOnClickListener {
                startActivity(Intent(this@SettingsActivity, ControlPolicyActivity::class.java))
            }
        }
        column.addView(policyButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })
        val auditButton = Button(this).apply {
            text = "查看操控审计日志"
            setOnClickListener { showControlLogDialog() }
        }
        column.addView(auditButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })
        val exportAuditButton = Button(this).apply {
            text = "导出操控审计日志（TXT）"
            setOnClickListener { chooseControlLogTarget() }
        }
        column.addView(exportAuditButton, LinearLayout.LayoutParams(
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
            val spec = RuntimeInstaller.currentSpec(this)
            val appVersion = runCatching {
                packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
            }.getOrDefault("?")
            buildString {
                append("App：DSH Lite ").append(appVersion).append('\n')
                append("DSH：").append(spec.dshVersion).append('\n')
                append("Node：").append(spec.nodeVersion).append('\n')
                append("Ubuntu：").append(spec.ubuntuVersion).append('\n')
                append("PRoot：").append(spec.prootVersion).append('\n')
                append("ABI：").append(spec.abi).append('\n')
                append("运行时来源：").append(if (RuntimeInstaller.isImportedRuntime(this@SettingsActivity)) "导入包（独立更新）" else "APK 内置").append('\n')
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
        vivoGuideText?.let { guide ->
            guide.text = DeviceHints.vivoA11yGuide(
                Build.VERSION.SDK_INT,
                AccessibilityKeeper.wanted(this),
                AccessibilityKeeper.granted(this),
            )
        }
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
        if (action == DshService.ACTION_START) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun startEngine() {
        if (rebuilding || dataOp != null) return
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
        if (rebuilding || dataOp != null) return
        waitingForRestart = false
        sendAction(DshService.ACTION_STOP)
    }

    private fun restartEngine() {
        if (rebuilding || dataOp != null || waitingForRestart) return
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
        if (rebuilding || dataOp != null) return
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
                    versionText.text = readRuntimeInfo()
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

    // ---- user-data backup / restore, runtime update pack, and log export ----

    private fun isDataBusy(): Boolean = rebuilding || dataOp != null

    private fun engineActive(): Boolean =
        EngineState.phase == "running" || EngineState.phase == "starting"

    private fun confirmBackup() {
        if (isDataBusy()) return
        AlertDialog.Builder(this)
            .setTitle("备份用户数据")
            .setMessage("将打包 DSH 配置、登录凭据、会话和 /root/workspace，保存为你选择位置的文件。\n\n推荐使用口令加密：恢复时必须输入正确口令；口令不会保存在 App 中，忘记后无法找回。\n\n明文 ZIP 不加密，可能泄露 API Key 与会话内容；请只在可信位置保存，或选择加密备份。\n\n备份前会停止引擎，完成后按原状态启动。")
            .setPositiveButton("加密备份（推荐）") { _, _ -> promptBackupPassword() }
            .setNeutralButton("明文 ZIP") { _, _ -> startBackupFlow(encrypted = false, password = null) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun promptBackupPassword() {
        if (isDataBusy()) return
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
        }
        val password = EditText(this).apply {
            hint = "备份口令（至少 ${BackupCrypto.MIN_PASSWORD_CHARS} 个字符）"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
        }
        val confirm = EditText(this).apply {
            hint = "再次输入口令"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
        }
        column.addView(password, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        column.addView(confirm, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        val dialog = AlertDialog.Builder(this)
            .setTitle("设置备份口令")
            .setMessage("口令不会保存在 App 中；忘记口令将无法恢复这个备份。")
            .setView(column)
            .setPositiveButton("继续", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val first = password.text.toString()
                val second = confirm.text.toString()
                if (first.length < BackupCrypto.MIN_PASSWORD_CHARS) {
                    password.error = "口令至少 ${BackupCrypto.MIN_PASSWORD_CHARS} 个字符"
                    return@setOnClickListener
                }
                if (first != second) {
                    confirm.error = "两次输入不一致"
                    return@setOnClickListener
                }
                password.text?.clear()
                confirm.text?.clear()
                dialog.dismiss()
                startBackupFlow(encrypted = true, password = first)
            }
        }
        dialog.show()
    }

    private fun confirmRestore() {
        if (isDataBusy()) return
        AlertDialog.Builder(this)
            .setTitle("恢复用户数据")
            .setMessage("将用所选备份替换当前 DSH 配置、登录凭据、会话和 /root/workspace。\n\n恢复前会停止引擎；建议先备份当前数据。备份可能包含 API Key 与会话内容：加密备份在选择文件后要求输入口令；旧版明文 ZIP 不加密，请确认来源可信。若文件校验失败或口令错误，当前数据不会被改动。继续吗？")
            .setPositiveButton("选择备份文件") { _, _ -> startRestoreFlow() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun startBackupFlow(encrypted: Boolean, password: String?) {
        if (isDataBusy()) return
        pendingBackupPassword = password
        dataOp = OP_BACKUP
        dataOpRestart = engineActive()
        waitingForRestart = false
        beginDataStop("正在停止引擎以备份用户数据…") {
            try {
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    if (encrypted) {
                        type = "application/octet-stream"
                        putExtra(Intent.EXTRA_TITLE, "dsh-lite-backup-$stamp.dshenc")
                    } else {
                        type = "application/zip"
                        putExtra(Intent.EXTRA_TITLE, "dsh-lite-backup-$stamp.zip")
                    }
                }
                startActivityForResult(intent, REQUEST_EXPORT_BACKUP)
            } catch (e: Exception) {
                finishDataOp("无法打开文件选择器：${e.message ?: e.javaClass.simpleName}", true)
            }
        }
    }

    private fun startRestoreFlow() {
        if (isDataBusy()) return
        dataOp = OP_RESTORE
        dataOpRestart = engineActive()
        waitingForRestart = false
        beginDataStop("正在停止引擎以恢复用户数据…") {
            try {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(intent, REQUEST_IMPORT_BACKUP)
            } catch (e: Exception) {
                finishDataOp("无法打开文件选择器：${e.message ?: e.javaClass.simpleName}", true)
            }
        }
    }

    /**
     * If the engine was running, stop it (with DshService's stop action) and
     * call [afterStop] once it reports stopped. Otherwise continue immediately.
     * The data operation must already have set [dataOp].
     */
    private fun beginDataStop(status: String, afterStop: () -> Unit) {
        if (dataOp == null) return
        if (engineActive()) {
            EngineState.phase = "installing"
            EngineState.status = status
            sendAction(DshService.ACTION_STOP)
            waitForStopForData(afterStop, 0)
        } else {
            afterStop()
        }
    }

    private fun waitForStopForData(afterStop: () -> Unit, attempt: Int) {
        if (dataOp == null || isFinishing) return
        if (EngineState.phase == "stopped") {
            afterStop()
            return
        }
        if (attempt >= 40) {
            finishDataOp("停止引擎超时，请稍后重试", true)
            return
        }
        handler.postDelayed({ waitForStopForData(afterStop, attempt + 1) }, 250)
    }

    private fun runBackupExport(uri: Uri) {
        val password = pendingBackupPassword
        pendingBackupPassword = null
        Thread({
            var passwordChars: CharArray? = null
            try {
                EngineState.phase = "installing"
                EngineState.status = if (password != null) "正在加密并备份用户数据…" else "正在备份用户数据…"
                val output = contentResolver.openOutputStream(uri)
                    ?: throw IllegalStateException("无法写入所选文件")
                val info = output.use { out ->
                    val target = if (password == null) {
                        out
                    } else {
                        val chars = password.toCharArray()
                        passwordChars = chars
                        BackupCrypto.encryptingStream(out, chars)
                    }
                    DataBackup.export(this, target, UserData.rootDir(this))
                }
                val restart = dataOpRestart
                var message = "用户数据已备份：${info.entries} 个文件、${info.symlinks} 个符号链接"
                if (info.dereferenced > 0) message += "，已展开 ${info.dereferenced} 个外部链接为文件"
                if (info.skippedDangling > 0) message += "，跳过 ${info.skippedDangling} 个已失效的外部链接"
                message += if (password != null) "（已加密，请牢记口令）" else "（未加密，请妥善保管）"
                finishDataOp(message + if (restart) "，正在启动引擎…" else "")
            } catch (e: Throwable) {
                finishDataOp("备份失败：${e.message ?: e.javaClass.simpleName}", true)
            } finally {
                passwordChars?.fill('\u0000')
            }
        }, "dsh-backup").start()
    }

    private fun prepareBackupRestore(uri: Uri) {
        Thread({
            var temp: File? = null
            try {
                EngineState.phase = "installing"
                EngineState.status = "正在读取备份文件…"
                temp = SafFiles.copyToTemp(this, uri, "dsh-backup-restore-")
                val backupFile = temp
                runOnUiThread {
                    if (isFinishing || dataOp != OP_RESTORE) {
                        runCatching { backupFile.delete() }
                        if (isFinishing) finishDataOp("已取消恢复")
                        return@runOnUiThread
                    }
                    dataOpTemp = backupFile
                    if (BackupCrypto.isEncrypted(backupFile)) {
                        promptRestorePassword(backupFile)
                    } else {
                        runBackupRestoreFile(backupFile, null)
                    }
                }
            } catch (e: Throwable) {
                runCatching { temp?.delete() }
                finishDataOp("恢复失败：${e.message ?: e.javaClass.simpleName}", true)
            }
        }, "dsh-backup-copy").start()
    }

    private fun promptRestorePassword(file: File, errorMessage: String? = null) {
        if (dataOp != OP_RESTORE) return
        val input = EditText(this).apply {
            hint = "备份口令"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
        }
        val message = buildString {
            if (errorMessage != null) append(errorMessage).append("\n\n")
            append("请输入创建此加密备份时设置的口令。口令只用于本次恢复；错误口令不会修改当前数据。")
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("输入备份口令")
            .setMessage(message)
            .setView(input)
            .setPositiveButton("恢复", null)
            .setNegativeButton("取消") { _, _ -> finishDataOp("已取消恢复") }
            .setOnCancelListener { if (dataOp == OP_RESTORE) finishDataOp("已取消恢复") }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = input.text.toString()
                if (value.isEmpty()) {
                    input.error = "请输入口令"
                    return@setOnClickListener
                }
                input.text?.clear()
                dialog.dismiss()
                runBackupRestoreFile(file, value)
            }
        }
        dialog.show()
    }

    private fun runBackupRestoreFile(file: File, password: String?) {
        Thread({
            var decrypted: File? = null
            try {
                EngineState.phase = "installing"
                EngineState.status = if (password != null) "正在解密备份…" else "正在恢复用户数据…"
                val source = if (password == null) {
                    file
                } else {
                    val chars = password.toCharArray()
                    try {
                        val temp = File.createTempFile("dsh-backup-decrypted-", ".zip", cacheDir)
                        decrypted = temp
                        BackupCrypto.decryptFile(file, temp, chars)
                        temp
                    } finally {
                        chars.fill('\u0000')
                    }
                }
                EngineState.status = "正在恢复用户数据…"
                val info = DataBackup.restore(source, UserData.rootDir(this)) { count ->
                    EngineState.status = "正在恢复用户数据… 已处理 $count 个文件"
                }
                UserData.ensureMigrated(this)
                val restart = dataOpRestart
                finishDataOp(
                    "用户数据已恢复：${info.entries} 个文件、${info.symlinks} 个符号链接" +
                        if (restart) "，正在启动引擎…" else "，点击启动引擎后生效"
                )
            } catch (e: BackupCrypto.BackupPasswordException) {
                runOnUiThread {
                    if (dataOp == OP_RESTORE && !isFinishing) {
                        promptRestorePassword(file, "口令错误或备份已损坏，请重试。")
                    } else {
                        finishDataOp("恢复失败：${e.message ?: "口令错误"}", true)
                    }
                }
            } catch (e: Throwable) {
                finishDataOp("恢复失败：${e.message ?: e.javaClass.simpleName}", true)
            } finally {
                runCatching { decrypted?.delete() }
            }
        }, "dsh-backup-restore").start()
    }

    private fun chooseRuntimePack() {
        if (isDataBusy()) return
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/zip"
            }
            startActivityForResult(intent, REQUEST_IMPORT_RUNTIME)
        } catch (e: Exception) {
            Toast.makeText(this, "无法打开文件选择器：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** Validate a selected pack in the background, then let the user confirm. */
    private fun prepareRuntimePack(uri: Uri) {
        if (isDataBusy()) {
            Toast.makeText(this, "当前有其它数据操作在进行，请稍后再试", Toast.LENGTH_SHORT).show()
            return
        }
        Thread({
            var temp: File? = null
            try {
                temp = SafFiles.copyToTemp(this, uri, "dsh-runtime-pack-")
                val spec = RuntimePack.open(temp, RuntimeInstaller.detectAbi()).use { pack ->
                    if (!pack.verifyRootfs()) {
                        throw IllegalStateException("运行时包校验失败：rootfs 的 SHA-256 或大小不匹配")
                    }
                    pack.spec
                }
                val packFile = temp
                runOnUiThread {
                    if (isFinishing) {
                        runCatching { packFile.delete() }
                        return@runOnUiThread
                    }
                    AlertDialog.Builder(this)
                        .setTitle("导入运行时更新")
                        .setMessage(
                            "DSH ${spec.dshVersion} / Node ${spec.nodeVersion} / Ubuntu ${spec.ubuntuVersion}\n" +
                                "ABI：${spec.abi}\n\n" +
                                "将停止引擎并用该 rootfs 替换当前运行时；用户数据不变。\n" +
                                "本次只更新 rootfs（Node/DSH/Ubuntu），PRoot 原生库仍随 APK；如果导入失败会自动回滚到旧运行时。\n\n" +
                                "请只导入来自可信来源的运行时包。继续吗？"
                        )
                        .setPositiveButton("停止引擎并导入") { _, _ ->
                            pendingRuntimePack = packFile
                            pendingRuntimeSpec = spec
                            beginRuntimeImport()
                        }
                        .setNegativeButton("取消") { _, _ -> runCatching { packFile.delete() } }
                        .setOnCancelListener { runCatching { packFile.delete() } }
                        .show()
                }
            } catch (e: Throwable) {
                runCatching { temp?.delete() }
                runOnUiThread {
                    if (!isFinishing) {
                        Toast.makeText(
                            this,
                            "运行时包无效：${e.message ?: e.javaClass.simpleName}",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
        }, "dsh-runtime-pack-preview").start()
    }

    private fun beginRuntimeImport() {
        val pack = pendingRuntimePack
        val spec = pendingRuntimeSpec
        pendingRuntimePack = null
        pendingRuntimeSpec = null
        if (pack == null || spec == null) return
        if (isDataBusy()) {
            runCatching { pack.delete() }
            Toast.makeText(this, "当前有其它数据操作在进行，请稍后再试", Toast.LENGTH_SHORT).show()
            return
        }
        dataOp = OP_RUNTIME
        dataOpRestart = engineActive()
        dataOpTemp = pack
        waitingForRestart = false
        beginDataStop("正在停止引擎以导入运行时…") { runRuntimeImport() }
    }

    private fun runRuntimeImport() {
        val pack = dataOpTemp
        if (pack == null) {
            finishDataOp("运行时导入失败：找不到更新包", true)
            return
        }
        Thread({
            try {
                EngineState.phase = "installing"
                EngineState.status = "正在导入运行时…"
                val spec = RuntimeInstaller.importRuntimeZip(this, pack) { count ->
                    EngineState.status = "正在导入运行时… 已处理 $count 个文件"
                }
                UserData.ensureMigrated(this)
                val restart = dataOpRestart
                finishDataOp(
                    "运行时已导入：DSH ${spec.dshVersion} / Node ${spec.nodeVersion}" +
                        if (restart) "，正在启动引擎…" else "，点击启动引擎后生效"
                )
            } catch (e: Throwable) {
                finishDataOp("导入运行时失败：${e.message ?: e.javaClass.simpleName}", true)
            }
        }, "dsh-runtime-import").start()
    }

    /** End a data operation, clean its temp file and restart the engine if it was running. */
    private fun finishDataOp(message: String, error: Boolean = false) {
        val restart = dataOpRestart
        val temp = dataOpTemp
        dataOp = null
        dataOpRestart = false
        dataOpTemp = null
        pendingBackupPassword = null
        runCatching { temp?.delete() }
        EngineState.phase = "stopped"
        EngineState.status = if (error) "操作失败" else "已停止"
        runOnUiThread {
            if (!isFinishing) {
                versionText.text = readRuntimeInfo()
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                refreshState()
            }
            if (restart && RuntimeInstaller.isReady(this)) {
                sendAction(DshService.ACTION_START)
            }
        }
    }

    private fun readControlLog(): String {
        val file = File(File(filesDir, "logs"), "control.log")
        return if (file.isFile) runCatching { file.readText() }.getOrDefault("") else ""
    }

    private fun chooseControlLogTarget() {
        try {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "text/plain"
                putExtra(Intent.EXTRA_TITLE, "dsh-lite-control-log-$stamp.txt")
            }
            startActivityForResult(intent, REQUEST_EXPORT_CONTROL_LOG)
        } catch (e: Exception) {
            Toast.makeText(this, "无法打开文件选择器：${e.message}", Toast.LENGTH_LONG).show()
        }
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

    @SuppressLint("BatteryLife")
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
                "vivo / iQOO：设置 → 应用与权限 → 权限管理 → 自启动 / 后台运行允许；电池 → 后台耗电管理 → 允许后台高耗电；最近任务锁定。若手动开启的无障碍仍被系统清空，请使用设置页的“自动恢复无障碍”（需 WRITE_SECURE_SETTINGS）并保持引擎运行，而不是反复手动开启。"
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
            .setMessage("开启后，DSH 的模型可以请求读取当前屏幕、截图，并执行点击、滑动、输入文本、返回/桌面按键和打开应用。\n\n· 默认每次截图或动作都会在手机上弹出原生确认框，由你选择“允许本次”或“拒绝”（可在“手机操控策略”里按类别调整）\n· 支付/密码/验证码等敏感界面会被拦截\n· 系统设置、权限/安装、银行/支付/验证器等应用会被拦截\n· 不允许操控 DSH Lite 自身界面\n· 所有调用写入本地审计日志\n\n关闭 App 进程后总开关会自动复位为关闭。确定开启？")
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
        val vivoNote = if (DeviceHints.shouldShowVivoA11yGuide(Build.MANUFACTURER, Build.VERSION.SDK_INT)) {
            "\n\nvivo / Android 17 提示：手动开启可能在离开设置页或应用退到后台时被系统清空。" +
                "请直接启用“自动恢复无障碍”并授予 WRITE_SECURE_SETTINGS（可用 ADB 命令或 Shizuku），然后保持引擎运行。"
        } else {
            ""
        }
        if (!granted) {
            AlertDialog.Builder(this)
                .setTitle("开启「${item.label}」")
                .setMessage(item.explanation +
                    "\n\n提示：Android 13+ 侧载安装如果无障碍开关是灰色的或被自动弹回，请到 应用信息 → 右上角菜单 → 允许受限设置。\n" +
                    "vivo/iQOO：还需允许自启动、允许后台高耗电、忽略电池优化，并在最近任务锁定。" + vivoNote)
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
        when (requestCode) {
            REQUEST_OPEN_TREE -> {
                if (resultCode != RESULT_OK) return
                val uri = data?.data ?: return
                val ok = SharedFiles.setTree(this, uri)
                Toast.makeText(
                    this,
                    if (ok) "已选择目录：${SharedFiles.displayName(this) ?: uri.lastPathSegment}" else "无法持久化目录授权",
                    Toast.LENGTH_SHORT,
                ).show()
                refreshState()
            }
            REQUEST_EXPORT_BACKUP -> {
                if (dataOp != OP_BACKUP) return
                val uri = data?.data
                if (resultCode != RESULT_OK || uri == null) {
                    finishDataOp("已取消备份")
                } else {
                    runBackupExport(uri)
                }
            }
            REQUEST_IMPORT_BACKUP -> {
                if (dataOp != OP_RESTORE) return
                val uri = data?.data
                if (resultCode != RESULT_OK || uri == null) {
                    finishDataOp("已取消恢复")
                } else {
                    prepareBackupRestore(uri)
                }
            }
            REQUEST_IMPORT_RUNTIME -> {
                if (resultCode != RESULT_OK) return
                val uri = data?.data ?: return
                prepareRuntimePack(uri)
            }
            REQUEST_EXPORT_CONTROL_LOG -> {
                if (resultCode != RESULT_OK) return
                val uri = data?.data ?: return
                try {
                    SafFiles.writeText(this, uri, readControlLog().ifBlank { "（暂无操控记录）" })
                    Toast.makeText(this, "操控审计日志已导出", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "导出失败：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
            else -> return
        }
    }

    override fun onResume() {
        super.onResume()
        versionText.text = readRuntimeInfo()
        AccessibilityKeeper.checkInBackground(this)
        handler.removeCallbacks(refreshRunnable)
        handler.post(refreshRunnable)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        pendingBackupPassword = null
        handler.removeCallbacks(refreshRunnable)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_FOCUS_PERMISSION = "focus_permission"
        private const val REQUEST_RUNTIME_PERMISSION = 1001
        private const val REQUEST_OPEN_TREE = 1002
        private const val REQUEST_EXPORT_BACKUP = 1003
        private const val REQUEST_IMPORT_BACKUP = 1004
        private const val REQUEST_IMPORT_RUNTIME = 1005
        private const val REQUEST_EXPORT_CONTROL_LOG = 1006
        private const val OP_BACKUP = "backup"
        private const val OP_RESTORE = "restore"
        private const val OP_RUNTIME = "runtime"
        private val DARK_BG = Color.parseColor("#111318")
        private val DARK_TEXT = Color.parseColor("#E6E8EC")
        private val DARK_SUBTEXT = Color.parseColor("#A0A8B5")
        private val LIGHT_BG = Color.WHITE
        private val LIGHT_TEXT = Color.BLACK
        private val LIGHT_SUBTEXT = Color.parseColor("#444444")
    }
}
