package com.dshlite.preview

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class DeviceTool(
    val name: String,
    val description: String,
    val inputSchema: JSONObject,
    val handler: (JSONObject) -> Any,
) {
    fun descriptor(): JSONObject = JSONObject()
        .put("name", name)
        .put("description", description)
        .put("inputSchema", inputSchema)
}

/** Either a plain text result or MCP content blocks (e.g. an image screenshot). */
class DeviceToolResult(val content: JSONArray, val isError: Boolean = false) {
    fun toJson(): JSONObject = JSONObject()
        .put("content", content)
        .put("isError", isError)

    companion object {
        fun text(text: String): DeviceToolResult = DeviceToolResult(
            JSONArray().put(JSONObject().put("type", "text").put("text", text))
        )

        fun image(base64: String, mime: String, caption: String): DeviceToolResult {
            val arr = JSONArray()
                .put(JSONObject().put("type", "text").put("text", caption))
                .put(
                    JSONObject()
                        .put("type", "image")
                        .put("data", base64)
                        .put("mimeType", mime)
                )
            return DeviceToolResult(arr)
        }
    }
}

/** Registry of all read-only device tools exposed over MCP. */
object DeviceTools {
    fun all(context: Context): List<DeviceTool> {
        val noArgs = schema(JSONObject())
        return listOf(
            DeviceTool(
                "device_info",
                "读取这台 Android 设备的基础系统信息（品牌型号、Android 版本、CPU、内核、屏幕刷新率、电量、存储、内存、网络、传感器、时间与亮屏状态等），仅只读，无需额外授权。",
                noArgs,
            ) { DeviceInfo.collect(context) },

            DeviceTool(
                "installed_apps",
                "列出本机已安装的应用（名称、包名、版本号、是否系统应用）。仅只读，无需额外授权。默认只列出用户应用；可设置 include_system=true 包含系统应用，query 按名称或包名过滤，limit 默认 50、最大 200。",
                schema(
                    JSONObject()
                        .put("query", prop("string", "按应用名称或包名过滤的关键词"))
                        .put("include_system", prop("boolean", "是否包含系统应用，默认 false"))
                        .put("limit", prop("integer", "最多返回条数，默认 50，最大 200")),
                ),
            ) { args -> InstalledApps.query(context, args) },

            DeviceTool(
                "notifications",
                "读取最近收到的新通知（应用、标题、正文、时间）。只读。需要用户在 DSH Lite → 设置 → 数据权限 中开启“通知监听”，未授权时工具会报错；只能看到开启之后收到的通知，内存中最多保留最近 50 条，重启后清空。可用 package 指定包名，limit 默认 20、最大 50。",
                schema(
                    JSONObject()
                        .put("package", prop("string", "可选：只返回该包名的通知"))
                        .put("limit", prop("integer", "最多返回条数，默认 20，最大 50")),
                ),
            ) { args ->
                DataPermissions.require(context, DataPermissions.KEY_NOTIFICATIONS)
                NotificationStore.query(context, args)
            },

            DeviceTool(
                "usage_stats",
                "读取各应用最近的前台使用时长统计（只读、近似值）。需要用户开启“使用情况统计”（系统“使用情况访问”权限），未授权时工具会报错。hours 默认 24、范围 1–168；limit 默认 15、最大 50。",
                schema(
                    JSONObject()
                        .put("hours", prop("integer", "统计最近多少小时，默认 24，范围 1–168"))
                        .put("limit", prop("integer", "最多显示多少个应用，默认 15，最大 50")),
                ),
            ) { args ->
                DataPermissions.require(context, DataPermissions.KEY_USAGE)
                UsageStatsReader.query(context, args)
            },

            DeviceTool(
                "clipboard",
                "读取剪贴板当前文本（只读）。无需额外授权，但 Android 10+ 仅在 App 处于前台时可读，后台或失败时会报错。max_chars 默认 20000、范围 1000–100000。",
                schema(
                    JSONObject()
                        .put("max_chars", prop("integer", "最多返回字符数，默认 20000")),
                ),
            ) { args -> ClipboardReader.query(context, args) },

            DeviceTool(
                "shared_files",
                "只读访问用户通过系统文件选择器指定的一个文件夹（需要用户选择目录授权；未授权或未选择时报错）。action=list 列出目录（参数 path、query、limit 默认 100、最大 200）；action=read 读取文本文件内容（参数 path、max_chars 默认 20000、最大 100000，仅支持 2MB 以内的文本文件）。不能写入、删除或修改任何文件。",
                schema(
                    JSONObject()
                        .put("action", prop("string", "list（列出目录，默认）或 read（读取文本文件）"))
                        .put("path", prop("string", "相对所选目录的路径，例如 notes/todo.md"))
                        .put("query", prop("string", "list 时按文件名过滤的关键词"))
                        .put("limit", prop("integer", "list 最多返回条数，默认 100，最大 200"))
                        .put("max_chars", prop("integer", "read 最多返回字符数，默认 20000，最大 100000")),
                ),
            ) { args -> SharedFiles.query(context, args) },

            DeviceTool(
                "photos",
                "列出相册中最近图片的元数据（文件名、拍摄时间、分辨率、大小、MIME；不返回图片内容）。只读。需要用户授权“相册（图片）”，未授权时报错。days 默认 30、范围 1–365；limit 默认 20、最大 100；query 可按文件名过滤。",
                schema(
                    JSONObject()
                        .put("days", prop("integer", "最近多少天，默认 30，范围 1–365"))
                        .put("limit", prop("integer", "最多返回多少张，默认 20，最大 100"))
                        .put("query", prop("string", "按文件名过滤的关键词")),
                ),
            ) { args ->
                DataPermissions.require(context, DataPermissions.KEY_PHOTOS)
                PhotosReader.query(context, args)
            },

            DeviceTool(
                "contacts_search",
                "按姓名或号码关键词搜索联系人（姓名、号码、号码类型；只读）。需要用户授权“通讯录”（READ_CONTACTS），未授权时报错。query 必填；为避免全量导出，不支持无关键词列出全部联系人。limit 默认 20、最大 100。",
                schema(
                    JSONObject()
                        .put("query", prop("string", "姓名或号码关键词（必填）"))
                        .put("limit", prop("integer", "最多返回条数，默认 20，最大 100")),
                    required = listOf("query"),
                ),
            ) { args ->
                DataPermissions.require(context, DataPermissions.KEY_CONTACTS)
                ContactsReader.query(context, args)
            },

            DeviceTool(
                "calendar_events",
                "读取未来若干天的日历事件（标题、开始/结束时间、地点、描述、日历名称；只读，包含重复事件的实例）。需要用户授权“日历”（READ_CALENDAR），未授权时报错。days 默认 7、范围 1–365；limit 默认 20、最大 100。",
                schema(
                    JSONObject()
                        .put("days", prop("integer", "查询未来多少天，默认 7，范围 1–365"))
                        .put("limit", prop("integer", "最多返回条数，默认 20，最大 100")),
                ),
            ) { args ->
                DataPermissions.require(context, DataPermissions.KEY_CALENDAR)
                CalendarReader.query(context, args)
            },

            DeviceTool(
                "location",
                "获取设备当前位置（纬度、经度、精度、来源、时间；只读，单次定位，不做后台持续定位）。需要用户授权“位置”（精确或大致位置均可），未授权时报错；App 需要在前台。timeout_ms 默认 8000、范围 2000–12000；超时会回退到最近已知位置。",
                schema(
                    JSONObject()
                        .put("timeout_ms", prop("integer", "等待单次定位的最长时间（毫秒），默认 8000，范围 2000–12000")),
                ),
            ) { args ->
                DataPermissions.require(context, DataPermissions.KEY_LOCATION)
                LocationReader.query(context, args)
            },

            DeviceTool(
                "sms_search",
                "按关键词或时间范围搜索短信（号码、正文、时间、类型；只读）。需要用户授权“短信”（READ_SMS），未授权时报错。短信可能包含验证码等敏感内容，调用前请确认用户确有此需求，并在回答中避免不必要地复述敏感信息。query 可选；days 默认 7、范围 1–365；limit 默认 20、最大 100。",
                schema(
                    JSONObject()
                        .put("query", prop("string", "可选：按号码或正文关键词搜索"))
                        .put("days", prop("integer", "最近多少天，默认 7，范围 1–365"))
                        .put("limit", prop("integer", "最多返回条数，默认 20，最大 100")),
                ),
            ) { args ->
                DataPermissions.require(context, DataPermissions.KEY_SMS)
                SmsReader.query(context, args)
            },

            DeviceTool(
                "call_log",
                "读取最近的通话记录（号码、联系人、呼入/呼出/未接类型、时间、时长；只读）。需要用户授权“通话记录”（READ_CALL_LOG），未授权时报错。days 默认 7、范围 1–365；limit 默认 20、最大 100。",
                schema(
                    JSONObject()
                        .put("days", prop("integer", "最近多少天，默认 7，范围 1–365"))
                        .put("limit", prop("integer", "最多显示条数，默认 20，最大 100")),
                ),
            ) { args ->
                DataPermissions.require(context, DataPermissions.KEY_CALL_LOG)
                CallLogReader.query(context, args)
            },

            DeviceTool(
                "ui_dump",
                "读取当前前台界面的无障碍节点树（应用包名、文本、控件类型、可点击/可编辑状态、屏幕像素坐标等），只读。需要用户开启“屏幕读取（无障碍）”，未授权时报错。密码框文本会隐藏；系统设置/权限/安装/金融等敏感应用与含支付/验证码等敏感关键词的界面会被拦截。max_nodes 默认 200、最大 500；include_bounds 默认 true；include_view_ids 默认 false。",
                schema(
                    JSONObject()
                        .put("max_nodes", prop("integer", "最多返回节点数，默认 200，最大 500"))
                        .put("include_bounds", prop("boolean", "是否返回屏幕像素坐标，默认 true"))
                        .put("include_view_ids", prop("boolean", "是否返回资源 ID，默认 false")),
                ),
            ) { args -> ControlTools.uiDump(context, args) },

            DeviceTool(
                "current_app",
                "返回当前前台应用的名称与包名（只读）。需要无障碍授权。",
                noArgs,
            ) { ControlTools.currentApp(context) },

            DeviceTool(
                "screen_shot",
                "截取当前屏幕并返回图片（JPEG）。需要 Android 11+、无障碍授权、开启“手机操控总开关”和“悬浮确认窗”，且每次都会在手机上弹窗由用户确认；敏感界面会被拦截。只读截图，不会点击或输入。",
                noArgs,
            ) { ControlTools.screenShot(context) },

            DeviceTool(
                "tap",
                "点击一次。可用 x/y 屏幕像素坐标（从 ui_dump 的 bounds 取得），也可提供 text / content_desc / view_id 让无障碍树查找唯一的可见节点并点击其中心。文本和描述优先精确匹配，无精确匹配时接受唯一的包含匹配；匹配多个会报错。需要无障碍、手机操控总开关和悬浮确认窗，每次调用都会在手机上弹窗由用户确认；不允许操控 DSH Lite 自身界面，敏感界面会被拦截。",
                schema(
                    JSONObject()
                        .put("x", prop("integer", "屏幕像素 x 坐标"))
                        .put("y", prop("integer", "屏幕像素 y 坐标"))
                        .put("text", prop("string", "可选：要点击的节点可见文本"))
                        .put("view_id", prop("string", "可选：资源 ID（可用 ui_dump 的 include_view_ids 查看）"))
                        .put("content_desc", prop("string", "可选：节点 content-desc")),
                ),
            ) { args -> ControlTools.tap(context, args) },

            DeviceTool(
                "swipe",
                "从 (x1,y1) 滑动到 (x2,y2)。需要无障碍、手机操控总开关和悬浮确认窗，每次调用都会在手机上弹窗确认；不允许操控 DSH Lite 自身界面，敏感界面会被拦截。坐标单位为屏幕像素；duration_ms 默认 300、范围 50–3000。",
                schema(
                    JSONObject()
                        .put("x1", prop("integer", "起点 x（屏幕像素）"))
                        .put("y1", prop("integer", "起点 y（屏幕像素）"))
                        .put("x2", prop("integer", "终点 x（屏幕像素）"))
                        .put("y2", prop("integer", "终点 y（屏幕像素）"))
                        .put("duration_ms", prop("integer", "滑动持续时间毫秒，默认 300，范围 50–3000")),
                    required = listOf("x1", "y1", "x2", "y2"),
                ),
            ) { args -> ControlTools.swipe(context, args) },

            DeviceTool(
                "input_text",
                "向当前获得输入焦点的可编辑输入框写入文本（默认替换原文本，append=true 时追加）。需要无障碍、手机操控总开关和悬浮确认窗；每次都会在手机上弹窗确认并显示文本摘要；不能写入密码框；敏感界面会被拦截。优先使用 ACTION_SET_TEXT，失败时会临时使用剪贴板粘贴兜底并尽量恢复原剪贴板。",
                schema(
                    JSONObject()
                        .put("text", prop("string", "要写入的文本"))
                        .put("append", prop("boolean", "是否追加到现有文本后，默认 false")),
                    required = listOf("text"),
                ),
            ) { args -> ControlTools.inputText(context, args) },

            DeviceTool(
                "press_key",
                "执行系统按键：home（返回桌面）、back（返回）、recents（最近任务）。需要无障碍、手机操控总开关和悬浮确认窗；每次弹窗确认。",
                schema(
                    JSONObject()
                        .put("key", prop("string", "home、back 或 recents")),
                    required = listOf("key"),
                ),
            ) { args -> ControlTools.pressKey(context, args) },

            DeviceTool(
                "open_app",
                "打开指定应用（可用完整包名或应用名称关键词；关键词匹配多个时会列出候选包名）。需要手机操控总开关和悬浮确认窗，每次弹窗确认。",
                schema(
                    JSONObject()
                        .put("app", prop("string", "应用包名或名称关键词")),
                    required = listOf("app"),
                ),
            ) { args -> ControlTools.openApp(context, args) },

            DeviceTool(
                "system_info_permissions",
                "查看各项数据权限当前的授权状态，以及对应工具能读取什么。用于判断为什么某个工具报未授权；不会修改任何权限。",
                noArgs,
            ) { permissionStatus(context) },
        )
    }

    private fun permissionStatus(context: Context): String = buildString {
        append("数据权限状态（每次工具调用都会实时检查；未授权不会返回任何数据）：\n")
        for (item in DataPermissions.items) {
            if (item.key == DataPermissions.KEY_APP_NOTIFICATIONS) continue
            val granted = DataPermissions.isGranted(context, item.key)
            val status = when {
                item.key == DataPermissions.KEY_CLIPBOARD -> "无需授权（仅前台可读）"
                item.key == DataPermissions.KEY_SHARED_FILES ->
                    if (granted) "已选择目录" else "未选择目录（未授权）"
                item.key == DataPermissions.KEY_ACCESSIBILITY -> when {
                    !granted -> "未授权"
                    DshAccessibilityService.isConnected() -> "已授权（服务已连接）"
                    else -> "已授权，但无障碍服务未连接：请让用户重新开关无障碍，并检查自启动/后台高耗电/系统限制"
                }
                granted -> "已授权"
                else -> "未授权"
            }
            append("- ${item.label} [${item.key}]：$status — ${item.what}\n")
        }
        append("\n如需授权，请让用户打开「DSH Lite → 设置 → 数据权限」操作；模型无法自行授予权限。")
    }

    private fun prop(type: String, description: String): JSONObject =
        JSONObject().put("type", type).put("description", description)

    private fun schema(properties: JSONObject, required: List<String> = emptyList()): JSONObject =
        JSONObject()
            .put("type", "object")
            .put("properties", properties)
            .put("additionalProperties", false)
            .apply {
                if (required.isNotEmpty()) put("required", JSONArray(required))
            }
}
