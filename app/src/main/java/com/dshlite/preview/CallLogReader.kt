package com.dshlite.preview

import android.content.Context
import android.provider.CallLog
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Reads recent call log entries. Requires READ_CALL_LOG. */
object CallLogReader {
    fun query(context: Context, args: JSONObject): String {
        val days = args.optInt("days", 7).coerceIn(1, 365)
        val limit = args.optInt("limit", 20).coerceIn(1, 100)
        val since = System.currentTimeMillis() - days.toLong() * 86400_000L
        val projection = arrayOf(
            CallLog.Calls.NUMBER,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION,
            CallLog.Calls.CACHED_NAME,
        )
        val selection = "${CallLog.Calls.DATE} >= ?"
        val selectionArgs = arrayOf(since.toString())
        val sort = "${CallLog.Calls.DATE} DESC"
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        val rows = ArrayList<String>()
        var truncated = false
        try {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sort,
            )?.use { c ->
                while (c.moveToNext()) {
                    if (rows.size >= limit) {
                        truncated = true
                        break
                    }
                    val number = c.getString(0) ?: "未知号码"
                    val type = when (c.getInt(1)) {
                        CallLog.Calls.INCOMING_TYPE -> "呼入"
                        CallLog.Calls.OUTGOING_TYPE -> "呼出"
                        CallLog.Calls.MISSED_TYPE -> "未接"
                        CallLog.Calls.REJECTED_TYPE -> "拒接"
                        CallLog.Calls.BLOCKED_TYPE -> "拦截"
                        CallLog.Calls.VOICEMAIL_TYPE -> "语音信箱"
                        else -> "其他"
                    }
                    val date = c.getLong(2)
                    val duration = c.getLong(3)
                    val name = c.getString(4)
                    val who = if (name.isNullOrBlank()) number else "$name ($number)"
                    rows += "- [${fmt.format(Date(date))}] $type | $who | 通话 ${formatDuration(duration)}"
                }
            }
        } catch (e: SecurityException) {
            throw PermissionRequiredException(
                DataPermissions.KEY_CALL_LOG,
                DataPermissions.deniedMessage(context, DataPermissions.KEY_CALL_LOG),
            )
        } catch (e: Exception) {
            throw ToolFailureException("读取通话记录失败：${e.message ?: "未知错误"}")
        }
        return buildString {
            append("最近 $days 天的通话记录（只读，最多显示 $limit 条，按时间倒序）：\n")
            if (rows.isEmpty()) {
                append("（没有找到通话记录）")
            } else {
                rows.forEach { append(it).append('\n') }
                if (truncated) append("（结果更多，已截断；可减少天数或提高 limit，最大 100）")
            }
        }.trimEnd()
    }

    private fun formatDuration(seconds: Long): String {
        if (seconds <= 0) return "0 秒"
        val m = seconds / 60
        val s = seconds % 60
        return if (m > 0) "$m 分 $s 秒" else "$s 秒"
    }
}
