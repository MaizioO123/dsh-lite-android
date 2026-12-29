package com.dshlite.preview

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings

/** Thrown when a tool needs a permission the user has not granted yet. */
class PermissionRequiredException(val key: String, message: String) : Exception(message)

/** Thrown when a tool cannot serve the request for a user-facing reason. */
class ToolFailureException(message: String) : Exception(message)

/**
 * Registry of data-access permissions for the device-info tools.
 * Everything defaults to denied; every tool call re-checks the live state.
 */
object DataPermissions {
    const val PREFS = "dsh_lite_prefs"

    const val KEY_APP_NOTIFICATIONS = "app_notifications"
    const val KEY_PHOTOS = "photos"
    const val KEY_NOTIFICATIONS = "notifications"
    const val KEY_USAGE = "usage_stats"
    const val KEY_SHARED_FILES = "shared_files"
    const val KEY_CLIPBOARD = "clipboard"
    // Added in later releases:
    const val KEY_CONTACTS = "contacts"
    const val KEY_CALENDAR = "calendar"
    const val KEY_LOCATION = "location"
    const val KEY_SMS = "sms"
    const val KEY_CALL_LOG = "call_log"
    const val KEY_ACCESSIBILITY = "accessibility"
    const val KEY_OVERLAY = "overlay"

    enum class Kind { RUNTIME, SPECIAL, SAF, NONE }

    data class Item(
        val key: String,
        val label: String,
        val what: String,
        val explanation: String,
        val kind: Kind,
        val permissions: List<String> = emptyList(),
        val matchAny: Boolean = false,
    )

    /** Only the items implemented in this release are listed. */
    @SuppressLint("InlinedApi")
    val items: List<Item> = listOf(
        Item(
            key = KEY_APP_NOTIFICATIONS,
            label = "应用通知（授权提醒）",
            what = "允许 DSH Lite 显示前台服务通知和“需要授权”提醒通知",
            explanation = "Android 13+ 需要允许通知，DSH Lite 才能显示引擎的前台服务通知，并在工具因缺少授权而无法读取数据时发送一条本地提醒。\n\n拒绝或关闭后不影响工具本身和授权页面，只是收不到提醒通知。",
            kind = Kind.RUNTIME,
            permissions = listOf(Manifest.permission.POST_NOTIFICATIONS),
            matchAny = true,
        ),
        Item(
            key = KEY_PHOTOS,
            label = "相册（图片）",
            what = "读取相册中图片的文件名、拍摄时间、分辨率、大小等元数据",
            explanation = "将读取相册中图片的文件名、拍摄时间、分辨率与大小等基本信息（只读），不会删除或修改图片。\n\n授权后，DSH 的模型可以调用相册工具查询；读取到的数据会通过 DSH 发送给模型提供方。你可以随时在系统设置中撤销该权限。",
            kind = Kind.RUNTIME,
            permissions = listOf(photosPermission()),
        ),
        Item(
            key = KEY_NOTIFICATIONS,
            label = "通知内容",
            what = "读取开启通知监听后收到的新通知（标题、正文、应用、时间）",
            explanation = "开启后，DSH Lite 可以读取之后收到的新通知（标题、正文、应用、时间），只保留最近 50 条在内存中，退出进程后清空。不会读取开启前的历史通知。\n\n请只在你了解并接受风险时开启；读取到的数据会通过 DSH 发送给模型提供方。",
            kind = Kind.SPECIAL,
        ),
        Item(
            key = KEY_USAGE,
            label = "使用情况统计",
            what = "读取各应用的前台使用时长统计（最多最近 7 天）",
            explanation = "将读取各应用的前台使用时长统计（只读，最多最近 7 天），用于回答“最近用了哪些应用”这类问题。\n\n需要在系统“使用情况访问”页面手动开启；读取到的数据会通过 DSH 发送给模型提供方。可随时在系统设置中关闭。",
            kind = Kind.SPECIAL,
        ),
        Item(
            key = KEY_SHARED_FILES,
            label = "共享文件目录",
            what = "只读访问你通过系统文件选择器指定的一个文件夹",
            explanation = "选择一个文件夹后，DSH 只能读取你选中的目录内的文件列表和文本内容（只读），不会写入、删除或修改任何文件。\n\n可以随时更换目录或清除授权。读取到的数据会通过 DSH 发送给模型提供方。",
            kind = Kind.SAF,
        ),
        Item(
            key = KEY_CLIPBOARD,
            label = "剪贴板",
            what = "读取剪贴板当前文本",
            explanation = "剪贴板无需单独授权；但 Android 10+ 只允许 App 在前台时读取，读取时系统可能弹出提示。\n\n读取到的数据会通过 DSH 发送给模型提供方。",
            kind = Kind.NONE,
        ),
        Item(
            key = KEY_CONTACTS,
            label = "通讯录",
            what = "按姓名或号码搜索联系人（姓名、号码、号码类型）",
            explanation = "将读取联系人姓名与电话号码（只读）。工具要求按姓名或号码关键词搜索并限制返回条数，不会全量导出通讯录。\n\n读取到的数据会通过 DSH 发送给模型提供方。你可以随时在系统设置中撤销该权限。",
            kind = Kind.RUNTIME,
            permissions = listOf(Manifest.permission.READ_CONTACTS),
        ),
        Item(
            key = KEY_CALENDAR,
            label = "日历",
            what = "读取未来若干天的日历事件（标题、时间、地点、描述）",
            explanation = "将读取日历事件（标题、开始/结束时间、地点、描述、日历名称，只读），可限制查询天数与条数。\n\n读取到的数据会通过 DSH 发送给模型提供方。你可以随时在系统设置中撤销该权限。",
            kind = Kind.RUNTIME,
            permissions = listOf(Manifest.permission.READ_CALENDAR),
        ),
        Item(
            key = KEY_LOCATION,
            label = "位置",
            what = "单次读取设备当前位置（纬度、经度、精度、时间）",
            explanation = "将读取设备当前位置（只读；只做单次定位，不做后台持续定位）。你可以选择精确或大致位置；只授予大致位置时精度较低。\n\n读取到的数据会通过 DSH 发送给模型提供方。你可以随时在系统设置中撤销该权限。",
            kind = Kind.RUNTIME,
            permissions = listOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ),
            matchAny = true,
        ),
        Item(
            key = KEY_SMS,
            label = "短信",
            what = "按关键词或时间范围搜索短信（号码、正文、时间、类型）",
            explanation = "将读取短信内容（发件人/号码、正文、时间、类型，只读），可按关键词或时间范围搜索并限制条数。\n\n短信可能包含验证码、银行通知等高度敏感内容；读取到的数据会通过 DSH 发送给模型提供方。请只在确实需要时授权，可随时在系统设置中撤销。",
            kind = Kind.RUNTIME,
            permissions = listOf(Manifest.permission.READ_SMS),
        ),
        Item(
            key = KEY_CALL_LOG,
            label = "通话记录",
            what = "读取最近的通话记录（号码、联系人、类型、时间、时长）",
            explanation = "将读取通话记录（号码、联系人、呼入/呼出/未接类型、时间、时长，只读），可限制时间范围与条数。\n\n读取到的数据会通过 DSH 发送给模型提供方。你可以随时在系统设置中撤销该权限。",
            kind = Kind.RUNTIME,
            permissions = listOf(Manifest.permission.READ_CALL_LOG),
        ),
        Item(
            key = KEY_ACCESSIBILITY,
            label = "屏幕读取（无障碍）",
            what = "读取当前界面的文本、控件结构，供只读的 ui_dump / current_app 使用",
            explanation = "开启后，DSH Lite 的无障碍服务可以读取当前前台界面的文本、控件类型、可点击/可编辑状态与坐标，用于回答“屏幕上有什么”和后续的手机操控。\n\n该服务本身不点击、不输入；只有另外开启“手机操控总开关”后，截图/点击/滑动/输入/打开应用才可用，并且每次都会在手机上弹窗由你确认。密码框文本会隐藏，系统设置/权限/安装/金融等敏感界面会被拦截。\n\nAndroid 13+ 侧载应用如果无障碍开关是灰色的，请先到 应用信息 → 右上角菜单 → 允许受限设置。你可以随时在系统无障碍设置中关闭。",
            kind = Kind.SPECIAL,
        ),
        Item(
            key = KEY_OVERLAY,
            label = "悬浮确认窗（显示在其他应用上层）",
            what = "在 DSH Lite 处于后台、正在操控其他应用时，于屏幕上方显示确认弹窗",
            explanation = "手机操控需要在你当前正在使用的应用上方弹出确认框（显示将要点击/输入/截图的内容）。这需要“显示在其他应用上层”（悬浮窗）权限。\n\nDSH Lite 只用它在每次动作前显示确认弹窗和紧急停止入口，不会常驻遮挡屏幕。你可以随时在系统设置中撤销该权限。",
            kind = Kind.SPECIAL,
        ),
    )

    fun item(key: String): Item? = items.firstOrNull { it.key == key }

    /**
     * This app keeps targetSdk 28, so it stays on the legacy storage model:
     * READ_EXTERNAL_STORAGE is what the system checks for media on every
     * Android version (Android 13+ keeps it working for apps targeting ≤ 32).
     */
    fun photosPermission(): String = Manifest.permission.READ_EXTERNAL_STORAGE

    fun isGranted(context: Context, key: String): Boolean = when (key) {
        KEY_CLIPBOARD -> true
        KEY_APP_NOTIFICATIONS -> {
            val permissionOk = Build.VERSION.SDK_INT < 33 ||
                granted(context, Manifest.permission.POST_NOTIFICATIONS)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            permissionOk && nm?.areNotificationsEnabled() == true
        }
        KEY_PHOTOS -> item(KEY_PHOTOS)?.let { allGranted(context, it) } == true
        KEY_NOTIFICATIONS -> notificationListenerEnabled(context)
        KEY_USAGE -> usageAccessEnabled(context)
        KEY_SHARED_FILES -> SharedFiles.treeUri(context) != null
        KEY_ACCESSIBILITY -> DshAccessibilityService.isEnabled(context)
        KEY_OVERLAY -> Settings.canDrawOverlays(context)
        else -> {
            val item = item(key) ?: return false
            if (item.permissions.isEmpty()) false
            else if (item.matchAny) item.permissions.any { granted(context, it) }
            else item.permissions.all { granted(context, it) }
        }
    }

    private fun allGranted(context: Context, item: Item): Boolean =
        item.permissions.isNotEmpty() && item.permissions.all { granted(context, it) }

    private fun granted(context: Context, permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun statusLabel(context: Context, key: String): String = when (key) {
        KEY_APP_NOTIFICATIONS -> {
            val permissionOk = Build.VERSION.SDK_INT < 33 ||
                granted(context, Manifest.permission.POST_NOTIFICATIONS)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            when {
                !permissionOk -> "未开启（点击开启）"
                nm?.areNotificationsEnabled() != true -> "已在系统设置中关闭（点击开启）"
                else -> "已开启"
            }
        }
        KEY_CLIPBOARD -> "无需授权（仅前台可读）"
        KEY_PHOTOS -> if (isGranted(context, key)) "已授权" else "未授权（点击授权）"
        KEY_NOTIFICATIONS -> if (isGranted(context, key)) "已开启" else "未开启（点击开启）"
        KEY_USAGE -> if (isGranted(context, key)) "已开启" else "未开启（点击开启）"
        KEY_SHARED_FILES -> if (isGranted(context, key)) "已选择目录" else "未选择（点击选择）"
        KEY_ACCESSIBILITY -> when {
            !isGranted(context, key) -> "未开启（点击开启）"
            DshAccessibilityService.isConnected() -> "已开启（已连接）"
            else -> "已开启（服务未连接）"
        }
        KEY_OVERLAY -> if (isGranted(context, key)) "已开启" else "未开启（点击开启）"
        else -> if (isGranted(context, key)) "已授权" else "未授权（点击授权）"
    }

    fun require(context: Context, key: String) {
        if (!isGranted(context, key)) {
            throw PermissionRequiredException(key, deniedMessage(context, key))
        }
    }

    fun deniedMessage(context: Context, key: String): String {
        if (key == KEY_ACCESSIBILITY) {
            return "未授权：无法读取当前界面。请让用户打开「DSH Lite → 设置 → 数据权限」，开启「屏幕读取（无障碍）」后再试。未授权时不会返回任何界面数据。"
        }
        if (key == KEY_OVERLAY) {
            return "未授权：缺少悬浮确认窗权限，无法在屏幕上显示确认框。请让用户打开「DSH Lite → 设置 → 数据权限」，开启「悬浮确认窗」后再试。未授权不会执行任何操作。"
        }
        val item = item(key)
        val label = item?.label ?: key
        return when (item?.kind) {
            Kind.SAF -> "未授权：尚未选择可读目录。请让用户打开「DSH Lite → 设置 → 数据权限」，为「$label」选择一个文件夹后再试。未授权时不会返回任何文件数据。"
            Kind.NONE -> "暂时无法读取「$label」。请让用户回到 DSH Lite 界面（App 需要在前台）后重试。"
            else -> "未授权：无法读取「$label」。请让用户打开「DSH Lite → 设置 → 数据权限」，开启「$label」后再试。未授权时不会返回任何数据。"
        }
    }

    private fun notificationListenerEnabled(context: Context): Boolean {
        val flat = Settings.Secure.getString(
            context.contentResolver, "enabled_notification_listeners"
        ) ?: return false
        val className = DshNotificationListener::class.java.name
        return flat.split(':').any { ComponentIds.matches(it, context.packageName, className) }
    }

    private fun usageAccessEnabled(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = try {
            if (Build.VERSION.SDK_INT >= 29) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
                )
            } else {
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
                )
            }
        } catch (_: Exception) {
            return false
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    // ---- local reminder when a tool is called without permission ----

    private const val CHANNEL_ID = "dsh_permission_alerts"
    private const val NOTIFY_BASE = 3000
    private const val REMIND_INTERVAL_MS = 10 * 60 * 1000L

    /**
     * Post a throttled local notification pointing at the settings row.
     * Never grants anything; the user still has to authorize by hand.
     */
    fun notifyIfNeeded(context: Context, key: String) {
        val item = item(key) ?: return
        if (item.kind == Kind.NONE) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (!nm.areNotificationsEnabled()) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = prefs.getLong("perm_notify_$key", 0L)
        if (now >= last && now - last < REMIND_INTERVAL_MS) return
        prefs.edit().putLong("perm_notify_$key", now).apply()

        val index = items.indexOf(item)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "授权提醒",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "DSH 的工具因缺少授权而无法读取数据时提醒"
        }
        nm.createNotificationChannel(channel)
        val intent = Intent(context, SettingsActivity::class.java).apply {
            putExtra(SettingsActivity.EXTRA_FOCUS_PERMISSION, key)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pending = PendingIntent.getActivity(
            context,
            NOTIFY_BASE + index,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("DSH Lite 需要「${item.label}」授权")
            .setContentText("点击前往设置页开启；未授权时无法读取相应数据。")
            .setStyle(
                Notification.BigTextStyle().bigText(
                    "DSH 的工具尝试读取「${item.label}」，但尚未获得授权。\n\n" +
                        "点击前往 DSH Lite 设置页的对应项目，由你决定是否授权。未授权时工具不会返回任何数据。"
                )
            )
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        runCatching { nm.notify(NOTIFY_BASE + index, notification) }
    }
}
