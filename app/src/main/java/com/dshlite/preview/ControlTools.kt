package com.dshlite.preview

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Phone-control tools (V2): read UI tree, screenshot, tap/swipe, text input,
 * global keys and opening apps. All write/action tools require the in-memory
 * master switch, overlay permission, a native confirmation and pass rate
 * limiting + sensitive-screen checks; every call is written to control.log.
 */
object ControlTools {
    private data class ScreenshotData(val bytes: ByteArray, val width: Int, val height: Int)

    private fun accessibilityOrThrow(context: Context): DshAccessibilityService {
        if (!DshAccessibilityService.isEnabled(context)) {
            throw PermissionRequiredException(
                DataPermissions.KEY_ACCESSIBILITY,
                DataPermissions.deniedMessage(context, DataPermissions.KEY_ACCESSIBILITY),
            )
        }
        val svc = DshAccessibilityService.instance
            ?: throw ToolFailureException("无障碍服务已启用但尚未连接，请在系统无障碍设置里关闭再重新开启 DSH Lite 后重试。")
        return svc
    }

    private fun controlOrThrow(context: Context) {
        if (!ControlGuard.isEnabled()) {
            throw ToolFailureException("手机操控总开关已关闭。请让用户在 DSH Lite → 设置 → 手机操控 中开启总开关后再试。")
        }
        if (!android.provider.Settings.canDrawOverlays(context)) {
            throw PermissionRequiredException(
                DataPermissions.KEY_OVERLAY,
                DataPermissions.deniedMessage(context, DataPermissions.KEY_OVERLAY),
            )
        }
    }

    private fun appLabel(context: Context, pkg: String): String {
        if (pkg.isEmpty()) return "未知应用"
        return try {
            val info = context.packageManager.getApplicationInfo(pkg, 0)
            context.packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            pkg
        }
    }

    private fun activeApp(context: Context, svc: DshAccessibilityService): Pair<String, AccessibilityNodeInfo?> {
        val root = svc.rootInActiveWindow
        val pkg = root?.packageName?.toString().orEmpty()
        return "${appLabel(context, pkg)} ($pkg)" to root
    }

    private fun denySelf(context: Context, tool: String, who: String) {
        if (who.endsWith("(${context.packageName})")) {
            ControlAudit.log(context, tool, who, "拦截：不允许操控 DSH Lite 自身界面")
            throw ToolFailureException("不允许操控 DSH Lite 自身界面（避免模型修改设置或授权），请让用户手动操作。")
        }
    }

    private fun requireUserAllow(context: Context, tool: String, summary: String, message: String) {
        if (!ControlGuard.checkRateLimit()) {
            ControlAudit.log(context, tool, summary, "频率限制")
            throw ToolFailureException("手机操控操作过于频繁（10 秒内最多 12 次），请稍后再试。")
        }
        if (!ControlPolicy.requiresConfirmation(context, tool)) {
            ControlAudit.log(context, tool, summary, "策略：此类别无需逐次确认")
            return
        }
        ControlAudit.log(context, tool, summary, "请求确认")
        val ok = ControlConfirmations.request(context, "确认手机操控", message, 60_000)
        if (!ok) {
            ControlAudit.log(context, tool, summary, "用户拒绝、超时或已停止")
            throw ToolFailureException("用户拒绝、确认超时或手机操控已停止，操作未执行。")
        }
        if (!ControlGuard.isEnabled()) {
            ControlAudit.log(context, tool, summary, "总开关已关闭")
            throw ToolFailureException("手机操控总开关已被关闭，操作未执行。")
        }
        ControlAudit.log(context, tool, summary, "用户允许")
    }

    private fun realDisplaySize(context: Context): Pair<Int, Int> {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
    }

    // ---- read-only tools (need accessibility only) ----

    fun uiDump(context: Context, args: JSONObject): String {
        val svc = accessibilityOrThrow(context)
        val root = svc.rootInActiveWindow ?: throw ToolFailureException("当前没有可读取的活动窗口。")
        val pkg = root.packageName?.toString().orEmpty()
        val who = "${appLabel(context, pkg)} ($pkg)"
        val risk = SensitiveScreens.assess(context, root)
        if (risk.blocked) {
            ControlAudit.log(context, "ui_dump", "app=$pkg", "已拦截：${risk.reason}")
            throw ToolFailureException("敏感界面已拦截：${risk.reason}。不返回界面内容，请让用户手动操作。")
        }
        val maxNodes = args.optInt("max_nodes", 200).coerceIn(1, 500)
        val includeBounds = args.optBoolean("include_bounds", true)
        val includeIds = args.optBoolean("include_view_ids", false)
        val lines = ArrayList<String>()
        var visited = 0
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty() && visited < 2000 && lines.size < maxNodes) {
            val n = queue.removeFirst()
            visited++
            if (n.isVisibleToUser) {
                val cls = n.className?.toString()?.substringAfterLast('.') ?: "?"
                val text = nodeText(n)
                val desc = n.contentDescription?.toString()?.take(200).orEmpty()
                val flags = ArrayList<String>()
                if (n.isClickable) flags += "clickable"
                if (n.isEditable) flags += "editable"
                if (n.isScrollable) flags += "scrollable"
                if (n.isCheckable) flags += if (n.isChecked) "checked" else "unchecked"
                if (n.isPassword) flags += "password"
                if (!n.isEnabled) flags += "disabled"
                val parts = ArrayList<String>()
                parts += "#${lines.size} $cls"
                if (text.isNotEmpty()) parts += "\"$text\""
                if (desc.isNotBlank()) parts += "desc=\"$desc\""
                if (includeIds) n.viewIdResourceName?.let { parts += "id=$it" }
                if (includeBounds) {
                    val r = Rect()
                    n.getBoundsInScreen(r)
                    parts += "bounds=[${r.left},${r.top}][${r.right},${r.bottom}]"
                }
                if (flags.isNotEmpty()) parts += flags.joinToString(",")
                lines += parts.joinToString(" ")
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        ControlAudit.log(context, "ui_dump", "app=$pkg nodes=${lines.size}", "成功")
        return buildString {
            append("当前应用：$who\n")
            append("可见节点（最多 $maxNodes 个，遍历 $visited 个；坐标为屏幕像素）：\n")
            if (lines.isEmpty()) append("（没有可读的可见节点）\n")
            else lines.forEach { append(it).append('\n') }
            append("提示：tap 可用 bounds 中心坐标；密码框文本已隐藏；敏感界面不会返回内容。")
        }.trimEnd()
    }

    private fun nodeText(n: AccessibilityNodeInfo): String {
        val raw = n.text?.toString().orEmpty()
        if (raw.isEmpty()) return ""
        return if (n.isPassword) "••••（已隐藏）" else raw.take(200)
    }

    fun currentApp(context: Context): String {
        val svc = accessibilityOrThrow(context)
        val root = svc.rootInActiveWindow
        val pkg = root?.packageName?.toString().orEmpty()
        val who = "${appLabel(context, pkg)} ($pkg)"
        val policy = ControlPolicy.evaluate(context, pkg)
        if (policy.blocked) {
            ControlAudit.log(context, "current_app", "app=$pkg", "已拦截：${policy.reason}")
            throw ToolFailureException("当前应用已被手机操控策略拦截：${policy.reason}")
        }
        ControlAudit.log(context, "current_app", "app=$pkg", "成功")
        return "当前应用：$who"
    }

    // ---- master-switch tools (need accessibility + control + native confirmation) ----

    fun screenShot(context: Context): DeviceToolResult {
        val svc = accessibilityOrThrow(context)
        if (Build.VERSION.SDK_INT < 30) throw ToolFailureException("屏幕截图需要 Android 11 及以上。")
        controlOrThrow(context)
        val (who, root) = activeApp(context, svc)
        val risk = SensitiveScreens.assess(context, root)
        if (risk.blocked) {
            ControlAudit.log(context, "screen_shot", who, "已拦截：${risk.reason}")
            throw ToolFailureException("敏感界面已拦截：${risk.reason}，不截图。")
        }
        requireUserAllow(
            context, "screen_shot", "截图 $who",
            "操作：截取当前屏幕（$who）\n\n截图可能包含敏感信息；本次截图只在手机上读取后会发送给模型。",
        )
        runCatching { Thread.sleep(150) }
        var shot: ScreenshotData? = null
        var lastError: Exception? = null
        for (attempt in 0 until 2) {
            try {
                shot = takeScreenshot(svc)
                break
            } catch (e: Exception) {
                lastError = e
                if (attempt == 0) runCatching { Thread.sleep(300) }
            }
        }
        if (shot == null) {
            ControlAudit.log(context, "screen_shot", who, "失败：${lastError?.message}")
            throw if (lastError is ToolFailureException) lastError!!
            else ToolFailureException("截图失败：${lastError?.message ?: "未知错误"}")
        }
        ControlAudit.log(context, "screen_shot", who, "成功 ${shot.width}x${shot.height}")
        return DeviceToolResult.image(
            Base64.encodeToString(shot.bytes, Base64.NO_WRAP),
            "image/jpeg",
            "$who，截图 ${shot.width}x${shot.height}",
        )
    }

    fun tap(context: Context, args: JSONObject): String {
        val svc = accessibilityOrThrow(context)
        controlOrThrow(context)
        val (who, root) = activeApp(context, svc)
        denySelf(context, "tap", who)
        val risk = SensitiveScreens.assess(context, root)
        if (risk.blocked) {
            ControlAudit.log(context, "tap", who, "已拦截：${risk.reason}")
            throw ToolFailureException("敏感界面已拦截：${risk.reason}，请让用户手动操作。")
        }
        var x = args.optDouble("x", Double.NaN)
        var y = args.optDouble("y", Double.NaN)
        val textQuery = args.optString("text").trim()
        val viewIdQuery = args.optString("view_id").trim()
        val descQuery = args.optString("content_desc").trim()
        var matchedLabel = ""
        if (x.isNaN() || y.isNaN()) {
            if (textQuery.isEmpty() && viewIdQuery.isEmpty() && descQuery.isEmpty()) {
                throw ToolFailureException("请提供 x、y 屏幕像素坐标，或提供 text / view_id / content_desc 选择节点。")
            }
            if (root == null) throw ToolFailureException("当前没有可读取的活动窗口。")
            val matches = findNodeMatches(root, textQuery, viewIdQuery, descQuery)
            if (matches.isEmpty()) {
                throw ToolFailureException("未找到匹配的可见节点；请用 ui_dump 查看 text / content_desc / view_id。")
            }
            if (matches.size > 1) {
                throw ToolFailureException("匹配到 ${matches.size} 个节点，请用更精确的条件或 x、y 坐标。")
            }
            val node = matches.first()
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (bounds.width() <= 0 || bounds.height() <= 0) {
                throw ToolFailureException("匹配节点的屏幕范围为空，无法点击。")
            }
            x = (bounds.left + bounds.right) / 2.0
            y = (bounds.top + bounds.bottom) / 2.0
            matchedLabel = buildString {
                append(" [")
                if (textQuery.isNotEmpty()) append("text=$textQuery ")
                if (viewIdQuery.isNotEmpty()) append("view_id=$viewIdQuery ")
                if (descQuery.isNotEmpty()) append("content_desc=$descQuery ")
                append("]")
            }
        }
        val size = realDisplaySize(context)
        if (x < 0 || y < 0 || x >= size.first || y >= size.second) {
            throw ToolFailureException("坐标超出屏幕范围（0..${size.first - 1}, 0..${size.second - 1}）。")
        }
        val summary = "点击 (${x.toInt()}, ${y.toInt()}) @ $who$matchedLabel"
        requireUserAllow(
            context, "tap", summary,
            "操作：在屏幕坐标 (${x.toInt()}, ${y.toInt()}) 点击一次\n当前应用：$who\n\n点击可能触发不可撤销的操作，请确认目标位置。",
        )
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
            lineTo(x.toFloat() + 0.5f, y.toFloat() + 0.5f)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 100))
            .build()
        val ok = dispatchGesture(svc, gesture)
        ControlAudit.log(context, "tap", summary, if (ok) "成功" else "失败")
        if (!ok) throw ToolFailureException("点击手势未执行成功（可能被系统中断）。")
        return "已点击 (${x.toInt()}, ${y.toInt()})，当前应用：$who$matchedLabel"
    }

    fun swipe(context: Context, args: JSONObject): String {
        val svc = accessibilityOrThrow(context)
        controlOrThrow(context)
        val (who, root) = activeApp(context, svc)
        denySelf(context, "swipe", who)
        val risk = SensitiveScreens.assess(context, root)
        if (risk.blocked) {
            ControlAudit.log(context, "swipe", who, "已拦截：${risk.reason}")
            throw ToolFailureException("敏感界面已拦截：${risk.reason}，请让用户手动操作。")
        }
        val x1 = args.optDouble("x1", Double.NaN)
        val y1 = args.optDouble("y1", Double.NaN)
        val x2 = args.optDouble("x2", Double.NaN)
        val y2 = args.optDouble("y2", Double.NaN)
        if (x1.isNaN() || y1.isNaN() || x2.isNaN() || y2.isNaN()) {
            throw ToolFailureException("请提供 x1、y1、x2、y2 屏幕像素坐标。")
        }
        val duration = args.optInt("duration_ms", 300).coerceIn(50, 3000)
        val size = realDisplaySize(context)
        val pts = listOf(x1 to y1, x2 to y2)
        if (pts.any { it.first < 0 || it.second < 0 || it.first >= size.first || it.second >= size.second }) {
            throw ToolFailureException("滑动坐标超出屏幕范围。")
        }
        val summary = "滑动 (${x1.toInt()}, ${y1.toInt()})→(${x2.toInt()}, ${y2.toInt()}) ${duration}ms @ $who"
        requireUserAllow(
            context, "swipe", summary,
            "操作：从 (${x1.toInt()}, ${y1.toInt()}) 滑动到 (${x2.toInt()}, ${y2.toInt()})，持续 ${duration}ms\n当前应用：$who",
        )
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration.toLong()))
            .build()
        val ok = dispatchGesture(svc, gesture)
        ControlAudit.log(context, "swipe", summary, if (ok) "成功" else "失败")
        if (!ok) throw ToolFailureException("滑动手势未执行成功（可能被系统中断）。")
        return "已滑动，当前应用：$who"
    }

    fun inputText(context: Context, args: JSONObject): String {
        val svc = accessibilityOrThrow(context)
        controlOrThrow(context)
        val (who, root) = activeApp(context, svc)
        denySelf(context, "input_text", who)
        val risk = SensitiveScreens.assess(context, root)
        if (risk.blocked) {
            ControlAudit.log(context, "input_text", who, "已拦截：${risk.reason}")
            throw ToolFailureException("敏感界面已拦截：${risk.reason}，请让用户手动操作。")
        }
        val text = args.optString("text")
        if (text.isEmpty()) throw ToolFailureException("text 不能为空。")
        val append = args.optBoolean("append", false)
        val focus = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focus == null || !focus.isEditable) {
            throw ToolFailureException("当前没有处于输入焦点的可编辑输入框；请先让用户点一下目标输入框。")
        }
        if (focus.isPassword) throw ToolFailureException("目标输入框是密码框，已阻止写入。")
        val existing = if (append) focus.text?.toString().orEmpty() else ""
        val finalText = existing + text
        val summary = "写入 ${text.length} 字 @ $who${if (append) "（追加）" else ""}"
        val preview = text.replace("\n", " ").take(100) + if (text.length > 100) "…" else ""
        requireUserAllow(
            context, "input_text", summary,
            "操作：向当前输入框写入文本（共 ${text.length} 字${if (append) "，追加" else "，替换原内容"}）：\n\"$preview\"\n当前应用：$who\n\n如果输入框不支持直接写入，会临时使用剪贴板粘贴并尽量恢复原剪贴板。",
        )
        val bundle = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, finalText)
        }
        val currentSvc = DshAccessibilityService.instance ?: svc
        val freshFocus = currentSvc.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val target = if (freshFocus != null && freshFocus.isEditable && !freshFocus.isPassword) freshFocus else focus
        var method = "直接写入"
        var ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle)
        if (!ok) {
            ok = pasteFallback(context, target, finalText)
            if (ok) method = "剪贴板粘贴兜底"
        }
        ControlAudit.log(context, "input_text", summary, if (ok) "成功（$method）" else "失败")
        if (!ok) throw ToolFailureException("输入框不支持直接写入，剪贴板粘贴也失败；请让用户手动输入。")
        return "已写入 ${text.length} 个字符（$method，当前应用：$who）。"
    }

    /**
     * Best-effort fallback for custom editable fields that reject
     * ACTION_SET_TEXT. The confirmation dialog tells the user clipboard input
     * may be used; restore the old clip when readable, otherwise clear it so
     * the typed text (possibly sensitive) does not remain on the clipboard.
     */
    private fun pasteFallback(context: Context, node: AccessibilityNodeInfo, text: String): Boolean {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        val previous = runCatching { clipboard.primaryClip }.getOrNull()
        val set = runCatching { clipboard.setPrimaryClip(ClipData.newPlainText("DSH Lite input", text)) }.isSuccess
        if (!set) return false
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val pasted = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        runCatching { Thread.sleep(150) }
        if (previous != null && previous.itemCount > 0) {
            runCatching { clipboard.setPrimaryClip(previous) }
        } else {
            runCatching { clipboard.setPrimaryClip(ClipData.newPlainText("", "")) }
        }
        return pasted
    }

    private fun findNodeMatches(
        root: AccessibilityNodeInfo,
        textQuery: String,
        viewIdQuery: String,
        descQuery: String,
    ): List<AccessibilityNodeInfo> {
        val exact = ArrayList<AccessibilityNodeInfo>()
        val partial = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 2000) {
            val node = queue.removeFirst()
            visited++
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
            if (!node.isVisibleToUser) continue
            if (viewIdQuery.isNotEmpty()) {
                val id = node.viewIdResourceName ?: continue
                if (id != viewIdQuery && !id.endsWith("/$viewIdQuery")) continue
            }
            val nodeText = if (node.isPassword) "" else node.text?.toString().orEmpty()
            val nodeDesc = node.contentDescription?.toString().orEmpty()
            if (textQuery.isNotEmpty() && !nodeText.contains(textQuery, ignoreCase = true)) continue
            if (descQuery.isNotEmpty() && !nodeDesc.contains(descQuery, ignoreCase = true)) continue
            val exactText = textQuery.isEmpty() || nodeText.equals(textQuery, ignoreCase = true)
            val exactDesc = descQuery.isEmpty() || nodeDesc.equals(descQuery, ignoreCase = true)
            if (exactText && exactDesc) exact.add(node) else partial.add(node)
        }
        return exact.ifEmpty { partial }
    }

    fun pressKey(context: Context, args: JSONObject): String {
        val svc = accessibilityOrThrow(context)
        controlOrThrow(context)
        val key = args.optString("key").trim().lowercase(Locale.ROOT)
        val (action, label) = when (key) {
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME to "返回桌面"
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK to "返回"
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS to "最近任务"
            else -> throw ToolFailureException("key 只支持 home、back、recents。")
        }
        val (who, _) = activeApp(context, svc)
        val summary = "$label @ $who"
        requireUserAllow(context, "press_key", summary, "操作：执行系统按键“$label”\n当前应用：$who")
        val currentSvc = DshAccessibilityService.instance ?: svc
        val ok = currentSvc.performGlobalAction(action)
        ControlAudit.log(context, "press_key", summary, if (ok) "成功" else "失败")
        if (!ok) throw ToolFailureException("系统按键未执行成功。")
        return "已执行：$label"
    }

    fun openApp(context: Context, args: JSONObject): String {
        controlOrThrow(context)
        val query = args.optString("app").trim()
        if (query.isEmpty()) throw ToolFailureException("app 不能为空（包名或应用名称关键词）。")
        val pm = context.packageManager
        var intent: Intent? = pm.getLaunchIntentForPackage(query)
        var pkg = query
        var label = query
        if (intent == null) {
            val matches = ArrayList<Pair<String, String>>()
            try {
                for (ai in pm.getInstalledApplications(0)) {
                    val l = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(ai.packageName)
                    if (l.contains(query, true) || ai.packageName.contains(query, true)) {
                        if (matches.none { it.first == ai.packageName }) matches.add(ai.packageName to l)
                    }
                }
            } catch (_: Exception) {
            }
            if (matches.isEmpty()) {
                ControlAudit.log(context, "open_app", query, "失败：未找到应用")
                throw ToolFailureException("未找到应用：$query")
            }
            if (matches.size > 1) {
                ControlAudit.log(context, "open_app", query, "失败：多个匹配")
                throw ToolFailureException(
                    "匹配到多个应用，请用完整包名：" + matches.take(10).joinToString("；") {
                        "${it.second} (${it.first})"
                    }
                )
            }
            pkg = matches[0].first
            label = matches[0].second
            intent = pm.getLaunchIntentForPackage(pkg)
        }
        if (intent == null) {
            ControlAudit.log(context, "open_app", pkg, "失败：没有启动入口")
            throw ToolFailureException("应用 $label ($pkg) 没有可启动的界面。")
        }
        if (pkg == context.packageName) {
            ControlAudit.log(context, "open_app", "app=$pkg", "拦截：不允许打开 DSH Lite 自身")
            throw ToolFailureException("不允许通过手机操控打开 DSH Lite 自身界面。")
        }
        val policy = ControlPolicy.evaluate(context, pkg)
        if (policy.blocked) {
            ControlAudit.log(context, "open_app", "app=$pkg", "已拦截：${policy.reason}")
            throw ToolFailureException("应用已被手机操控策略拦截：${policy.reason}")
        }
        val summary = "打开 $label ($pkg)"
        requireUserAllow(context, "open_app", summary, "操作：打开应用 $label（$pkg）")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { context.startActivity(intent) }.isSuccess
        ControlAudit.log(context, "open_app", summary, if (ok) "成功" else "失败")
        if (!ok) throw ToolFailureException("启动应用失败：$label ($pkg)")
        return "已请求打开应用：$label ($pkg)"
    }

    // ---- internals ----

    private fun dispatchGesture(svc: DshAccessibilityService, gesture: GestureDescription): Boolean {
        val latch = CountDownLatch(1)
        val ok = AtomicBoolean(false)
        runCatching { Thread.sleep(180) }
        val current = DshAccessibilityService.instance ?: svc
        val rootPkg = runCatching { current.rootInActiveWindow?.packageName?.toString() }.getOrNull()
        return try {
            val accepted = current.dispatchGesture(
                gesture,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        ok.set(true)
                        latch.countDown()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        latch.countDown()
                    }
                },
                Handler(Looper.getMainLooper()),
            )
            Log.w(
                "ControlTools",
                "dispatchGesture accepted=$accepted sameInstance=${current === svc} root=$rootPkg caps=${current.serviceInfo?.capabilities}",
            )
            if (!accepted) latch.countDown()
            latch.await(5, TimeUnit.SECONDS) && ok.get()
        } catch (e: Exception) {
            Log.w("ControlTools", "dispatchGesture threw: ${e.message}")
            false
        }
    }

    private fun takeScreenshot(svc: DshAccessibilityService): ScreenshotData {
        if (Build.VERSION.SDK_INT < 30) throw ToolFailureException("屏幕截图需要 Android 11 及以上。")
        val latch = CountDownLatch(1)
        val resultRef = AtomicReference<ScreenshotData?>(null)
        val errorRef = AtomicReference<String?>(null)
        val executor = Executors.newSingleThreadExecutor()
        try {
            svc.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                executor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        try {
                            val hb = screenshot.hardwareBuffer
                            val wrapped = Bitmap.wrapHardwareBuffer(hb, screenshot.colorSpace)
                            val copy = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                            hb.close()
                            if (copy == null) {
                                errorRef.set("无法转换截图")
                            } else {
                                val out = ByteArrayOutputStream()
                                copy.compress(Bitmap.CompressFormat.JPEG, 80, out)
                                resultRef.set(ScreenshotData(out.toByteArray(), copy.width, copy.height))
                                copy.recycle()
                            }
                        } catch (e: Exception) {
                            errorRef.set(e.message ?: "转换截图失败")
                        } finally {
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        errorRef.set("系统截图失败（错误码 $errorCode）")
                        latch.countDown()
                    }
                },
            )
            if (!latch.await(10, TimeUnit.SECONDS)) throw ToolFailureException("截图超时")
        } finally {
            executor.shutdownNow()
        }
        return resultRef.get() ?: throw ToolFailureException(errorRef.get() ?: "截图失败")
    }
}
