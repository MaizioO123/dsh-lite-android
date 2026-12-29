package com.dshlite.preview

import android.content.ContentUris
import android.content.Context
import android.provider.CalendarContract
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Upcoming calendar events via the Instances table (handles recurring events). */
object CalendarReader {
    fun query(context: Context, args: JSONObject): String {
        val days = args.optInt("days", 7).coerceIn(1, 365)
        val limit = args.optInt("limit", 20).coerceIn(1, 100)
        val now = System.currentTimeMillis()
        val end = now + days.toLong() * 86400_000L
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, now)
        ContentUris.appendId(builder, end)
        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
        )
        val rows = ArrayList<String>()
        var truncated = false
        try {
            context.contentResolver.query(
                builder.build(),
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { c ->
                val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                while (c.moveToNext()) {
                    if (rows.size >= limit) {
                        truncated = true
                        break
                    }
                    val title = c.getString(0) ?: "(无标题)"
                    val begin = c.getLong(1)
                    val endTime = if (c.isNull(2)) 0L else c.getLong(2)
                    val allDay = if (c.isNull(3)) 0 else c.getInt(3)
                    val location = c.getString(4)
                    val desc = c.getString(5)
                    val calendarName = c.getString(6)
                    val sb = StringBuilder("- ")
                    if (allDay != 0) {
                        sb.append(dateFmt.format(Date(begin))).append(" 全天")
                    } else {
                        sb.append(fmt.format(Date(begin))).append("–").append(fmt.format(Date(endTime)))
                    }
                    sb.append(" | ").append(title)
                    if (!location.isNullOrBlank()) sb.append(" | 地点：").append(location)
                    if (!calendarName.isNullOrBlank()) sb.append(" | 日历：").append(calendarName)
                    if (!desc.isNullOrBlank()) {
                        sb.append(" | 描述：").append(desc.take(300))
                        if (desc.length > 300) sb.append("…")
                    }
                    rows += sb.toString()
                }
            }
        } catch (e: SecurityException) {
            throw PermissionRequiredException(
                DataPermissions.KEY_CALENDAR,
                DataPermissions.deniedMessage(context, DataPermissions.KEY_CALENDAR),
            )
        } catch (e: Exception) {
            throw ToolFailureException("读取日历失败：${e.message ?: "未知错误"}")
        }
        if (rows.isEmpty()) return "未来 $days 天内没有找到日历事件（日历为空、未授权，或系统限制）。"
        return buildString {
            append("未来 $days 天内的日历事件（只读，最多显示 $limit 条，按开始时间）：\n")
            rows.forEach { append(it).append('\n') }
            if (truncated) append("（结果更多，已截断；可减少天数或提高 limit，最大 100）")
        }.trimEnd()
    }
}
