package com.dshlite.preview

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AlertDialog
import android.app.AppOpsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import java.io.File

// Data-permission and accessibility dialogs/status, split from SettingsActivity.
private val REQUEST_RUNTIME_PERMISSION = SettingsActivity.REQUEST_RUNTIME_PERMISSION
private val REQUEST_OPEN_TREE = SettingsActivity.REQUEST_OPEN_TREE
private val EXTRA_FOCUS_PERMISSION = SettingsActivity.EXTRA_FOCUS_PERMISSION
private val DARK_TEXT = SettingsActivity.DARK_TEXT
private val LIGHT_TEXT = SettingsActivity.LIGHT_TEXT

internal fun SettingsActivity.autoRestoreLabel(): String {
    val wanted = AccessibilityKeeper.wanted(this)
    val granted = AccessibilityKeeper.granted(this)
    return when {
        !wanted && granted -> "自动恢复无障碍：已关闭（点击开启；额外权限已授予）"
        !wanted -> "自动恢复无障碍：未开启（点击配置）"
        !granted -> "自动恢复无障碍：已开启，但缺少系统设置权限（点击授权）"
        else -> "自动恢复无障碍：已开启（点击管理）"
    }
}

internal fun SettingsActivity.onAutoRestoreClicked() {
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

internal fun SettingsActivity.showAutoRestoreGrantDialog() {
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

internal fun SettingsActivity.grantViaShizuku() {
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

internal fun SettingsActivity.copyCommand(command: String) {
    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("ADB command", command))
    Toast.makeText(this, "ADB 命令已复制", Toast.LENGTH_SHORT).show()
}

internal fun SettingsActivity.onPermissionClicked(item: DataPermissions.Item) {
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

internal fun SettingsActivity.handleOverlayPermission(item: DataPermissions.Item) {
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

internal fun SettingsActivity.handleAccessibility(item: DataPermissions.Item) {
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

internal fun SettingsActivity.accessibilityDiagnosticsText(): String {
    val app = this
    val enabledList = Settings.Secure.getString(contentResolver, "enabled_accessibility_services") ?: "(null)"
    val enabledFlag = Settings.Secure.getInt(contentResolver, "accessibility_enabled", 0)
    val am = getSystemService(AccessibilityManager::class.java)
    val log = File(File(filesDir, "logs"), "accessibility.log")
    val tail = if (log.isFile) runCatching { log.readText().takeLast(4000) }.getOrDefault("") else ""
    return buildString {
        append("系统 accessibility_enabled：$enabledFlag\n")
        append("系统 enabled_accessibility_services：$enabledList\n")
        append("DSH 服务是否在系统列表中（兼容全/短格式）：${DshAccessibilityService.inSettingsList(app)}\n")
        append("AccessibilityManager 已启用列表包含本服务：${DshAccessibilityService.reportedByManager(app)}\n")
        append("DSH 服务是否已连接：${DshAccessibilityService.isConnected()}\n")
        append("综合判断是否已启用：${DshAccessibilityService.isEnabled(app)}\n")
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

internal fun SettingsActivity.restrictedSettingsLabel(): String {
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

internal fun SettingsActivity.showAccessibilityDiagnostics() {
    val text = accessibilityDiagnosticsText()
    AlertDialog.Builder(this)
        .setTitle("无障碍诊断")
        .setMessage(text)
        .setPositiveButton("关闭", null)
        .setNeutralButton("复制") { _, _ -> copyLog(text) }
        .setNegativeButton("刷新") { _, _ -> showAccessibilityDiagnostics() }
        .show()
}

internal fun SettingsActivity.openOverlaySettings() {
    runCatching {
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    }.onFailure { Toast.makeText(this, "无法打开悬浮窗权限设置", Toast.LENGTH_SHORT).show() }
}

internal fun SettingsActivity.handleRuntimePermission(item: DataPermissions.Item) {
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

internal fun SettingsActivity.handleSpecialAccess(item: DataPermissions.Item, action: String) {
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

internal fun SettingsActivity.openSystemSettings(action: String) {
    runCatching { startActivity(Intent(action)) }
        .onFailure { Toast.makeText(this, "无法打开系统设置页", Toast.LENGTH_SHORT).show() }
}

internal fun SettingsActivity.openAppDetailsSettings() {
    runCatching {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }.onFailure { Toast.makeText(this, "无法打开应用设置", Toast.LENGTH_SHORT).show() }
}

internal fun SettingsActivity.openAppNotificationSettings() {
    runCatching {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        startActivity(intent)
    }.onFailure { Toast.makeText(this, "无法打开应用通知设置", Toast.LENGTH_SHORT).show() }
}

internal fun SettingsActivity.handleSharedFiles(item: DataPermissions.Item) {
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

internal fun SettingsActivity.openTreePicker() {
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

internal fun SettingsActivity.focusPermissionFromIntent(intent: Intent?) {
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
