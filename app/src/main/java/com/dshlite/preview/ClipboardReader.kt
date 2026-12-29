package com.dshlite.preview

import android.content.ClipboardManager
import android.content.Context
import org.json.JSONObject

/** Reads the current clipboard text. Android 10+ only allows this while foregrounded. */
object ClipboardReader {
    fun query(context: Context, args: JSONObject): String {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: throw ToolFailureException("此设备不支持剪贴板")
        try {
            if (!cm.hasPrimaryClip()) {
                return "剪贴板为空（或 App 当前不在前台，系统禁止读取剪贴板）。"
            }
            val clip = cm.primaryClip ?: return "剪贴板为空（或 App 当前不在前台，系统禁止读取剪贴板）。"
            if (clip.itemCount <= 0) return "剪贴板为空"
            val item = clip.getItemAt(0)
            val text = item.coerceToText(context)?.toString().orEmpty()
            if (text.isEmpty()) {
                return "剪贴板当前内容不是可读文本（可能为空或非文本类型）。"
            }
            val max = args.optInt("max_chars", 20000).coerceIn(1000, 100000)
            val label = clip.description?.label?.toString().orEmpty()
            return buildString {
                append("剪贴板文本")
                if (label.isNotBlank()) append("（来源标签：").append(label).append("）")
                append("：\n")
                append(text.take(max))
                if (text.length > max) append("\n…（已截断，共 ${text.length} 字符）")
            }
        } catch (e: SecurityException) {
            throw ToolFailureException("当前无法读取剪贴板：Android 10+ 仅允许 App 处于前台时读取。请回到 DSH Lite 界面后重试。")
        } catch (e: Exception) {
            throw ToolFailureException("读取剪贴板失败：${e.message ?: "未知错误"}")
        }
    }
}
