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
import android.widget.CheckBox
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
    internal var darkTheme = false
    private lateinit var statusText: TextView
    private lateinit var versionText: TextView
    private lateinit var batteryText: TextView
    private var approvalText: TextView? = null
    @Volatile private var sandboxProbe: SandboxSupport.Probe? = null
    @Volatile private var sandboxProbing = false
    private lateinit var wakeButton: Button
    private lateinit var controlButton: Button
    internal lateinit var scrollView: ScrollView
    internal val permissionButtons = LinkedHashMap<String, Button>()
    private var autoRestoreButton: Button? = null
    private var vivoGuideText: TextView? = null
    internal var pendingRuntimePermission: String? = null
    private var rebuilding = false
    internal var waitingForRestart = false
    internal var dataOp: String? = null
    internal var dataOpRestart = false
    internal var dataOpTemp: File? = null
    @Volatile internal var workspaceOpRunning = false
    internal var pendingBackupPassword: String? = null
    private var pendingRuntimePack: File? = null
    private var pendingRuntimeSpec: RuntimeSpec? = null
    internal val handler = Handler(Looper.getMainLooper())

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

    internal fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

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
        val importWorkspaceButton = Button(this).apply {
            text = "导入文件到工作区（SAF）"
            setOnClickListener { chooseWorkspaceImport() }
        }
        column.addView(importWorkspaceButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        val exportWorkspaceButton = Button(this).apply {
            text = "导出工作区文件（SAF）"
            setOnClickListener { confirmWorkspaceExport() }
        }
        column.addView(exportWorkspaceButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        val workspaceNote = TextView(this).apply {
            text = "导入不会覆盖同名文件，会自动追加 -1、-2；导出会跳过符号链接。通过系统分享菜单发送的文本/文件会保存到工作区 Inbox。"
            textSize = 12f
            setTextColor(sub)
            setLineSpacing(0f, 1.25f)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        column.addView(workspaceNote)

        val repairWorkspaceButton = Button(this).apply {
            text = "修复未分组会话…"
            setOnClickListener { confirmWorkspaceRepair() }
        }
        column.addView(repairWorkspaceButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        val projectsButton = Button(this).apply {
            text = "项目工作区…"
            setOnClickListener {
                if (isDataBusy()) {
                    Toast.makeText(this@SettingsActivity, "当前有其它数据操作在进行，请稍后再试", Toast.LENGTH_SHORT).show()
                } else {
                    startActivity(Intent(this@SettingsActivity, ProjectsActivity::class.java))
                }
            }
        }
        column.addView(projectsButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        val storageButton = Button(this).apply {
            text = "存储占用（只读）…"
            setOnClickListener { startActivity(Intent(this@SettingsActivity, StorageActivity::class.java)) }
        }
        column.addView(storageButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        val updateTitle = TextView(this).apply {
            text = "应用更新"
            textSize = 18f
            setTextColor(fg)
            setPadding(0, dp(22), 0, 0)
        }
        column.addView(updateTitle)
        val updateNote = TextView(this).apply {
            text = "更新检查读取 GitHub Pages 上的更新清单，安装包从 GitHub Releases 下载。" +
                "下载后会校验大小、SHA-256、包名、版本与签名，再打开系统安装确认窗口；不会自动安装，也不包含运行时自动更新。"
            textSize = 12f
            setTextColor(sub)
            setLineSpacing(0f, 1.25f)
            setPadding(0, dp(6), 0, dp(6))
        }
        column.addView(updateNote)
        val updateButton = Button(this).apply {
            text = "检查更新…"
            setOnClickListener {
                if (isDataBusy()) {
                    Toast.makeText(this@SettingsActivity, "当前有其它数据操作在进行，请稍后再试", Toast.LENGTH_SHORT).show()
                } else {
                    UpdateManager.manualCheck(this@SettingsActivity)
                }
            }
        }
        column.addView(updateButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val autoUpdateCheck = CheckBox(this).apply {
            text = "自动检查更新（每天最多一次）"
            textSize = 13f
            setTextColor(fg)
            isChecked = UpdatePrefs.autoCheck(this@SettingsActivity)
            setOnCheckedChangeListener { _, checked ->
                UpdatePrefs.setAutoCheck(this@SettingsActivity, checked)
            }
        }
        column.addView(autoUpdateCheck, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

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

    internal fun refreshState() {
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

    internal fun isDataBusy(): Boolean =
        rebuilding || dataOp != null || workspaceOpRunning || WorkspaceFiles.importRunning

    internal fun engineActive(): Boolean =
        EngineState.phase == "running" || EngineState.phase == "starting"












    /**
     * If the engine was running, stop it (with DshService's stop action) and
     * call [afterStop] once it reports stopped. Otherwise continue immediately.
     * The data operation must already have set [dataOp].
     */
    internal fun beginDataStop(status: String, afterStop: () -> Unit) {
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

    internal fun waitForStopForData(afterStop: () -> Unit, attempt: Int) {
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
                                "签名：已验证（内置公钥）\n" +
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
    internal fun finishDataOp(message: String, error: Boolean = false) {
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


    // ---- data permissions ----
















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
            REQUEST_IMPORT_WORKSPACE -> {
                if (resultCode != RESULT_OK) {
                    Toast.makeText(this, "已取消导入工作区", Toast.LENGTH_SHORT).show()
                    return
                }
                startWorkspaceImport(selectedUris(data))
            }
            REQUEST_EXPORT_WORKSPACE -> {
                if (resultCode != RESULT_OK) {
                    Toast.makeText(this, "已取消导出工作区", Toast.LENGTH_SHORT).show()
                    return
                }
                val tree = data?.data ?: return
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        tree,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                }
                startWorkspaceExport(tree)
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
        UpdateManager.onResume(this)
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
        internal const val REQUEST_RUNTIME_PERMISSION = 1001
        internal const val REQUEST_OPEN_TREE = 1002
        internal const val REQUEST_EXPORT_BACKUP = 1003
        internal const val REQUEST_IMPORT_BACKUP = 1004
        internal const val REQUEST_IMPORT_RUNTIME = 1005
        internal const val REQUEST_EXPORT_CONTROL_LOG = 1006
        internal const val REQUEST_IMPORT_WORKSPACE = 1007
        internal const val REQUEST_EXPORT_WORKSPACE = 1008
        internal const val OP_BACKUP = "backup"
        internal const val OP_RESTORE = "restore"
        internal const val OP_RUNTIME = "runtime"
        internal const val OP_REPAIR = "repair"
        private val DARK_BG = Color.parseColor("#111318")
        internal val DARK_TEXT = Color.parseColor("#E6E8EC")
        private val DARK_SUBTEXT = Color.parseColor("#A0A8B5")
        private val LIGHT_BG = Color.WHITE
        internal val LIGHT_TEXT = Color.BLACK
        private val LIGHT_SUBTEXT = Color.parseColor("#444444")
    }
}
