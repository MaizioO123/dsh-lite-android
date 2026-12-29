package com.dshlite.preview

import android.content.Context
import android.provider.Telephony
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Searches SMS messages by keyword and/or time range. Requires READ_SMS. */
object SmsReader {
    fun query(context: Context, args: JSONObject): String {
        val keyword = args.optString("query", "").trim()
        val days = args.optInt("days", 7).coerceIn(1, 365)
        val limit = args.optInt("limit", 20).coerceIn(1, 100)
        val since = System.currentTimeMillis() - days.toLong() * 86400_000L
        val projection = arrayOf(
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
        )
        val selection = StringBuilder("${Telephony.Sms.DATE} >= ?")
        val selectionArgs = ArrayList<String>().apply { add(since.toString()) }
        if (keyword.isNotEmpty()) {
            selection.append(" AND (${Telephony.Sms.ADDRESS} LIKE ? OR ${Telephony.Sms.BODY} LIKE ?)")
            selectionArgs.add("%$keyword%")
            selectionArgs.add("%$keyword%")
        }
        val sort = "${Telephony.Sms.DATE} DESC"
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        val rows = ArrayList<String>()
        var truncated = false
        try {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                selection.toString(),
                selectionArgs.toTypedArray(),
                sort,
            )?.use { c ->
                while (c.moveToNext()) {
                    if (rows.size >= limit) {
                        truncated = true
                        break
                    }
                    val address = c.getString(0) ?: "未知号码"
                    val body = c.getString(1) ?: ""
                    val date = c.getLong(2)
                    val type = when (c.getInt(3)) {
                        Telephony.Sms.MESSAGE_TYPE_INBOX -> "收到"
                        Telephony.Sms.MESSAGE_TYPE_SENT -> "发送"
                        Telephony.Sms.MESSAGE_TYPE_DRAFT -> "草稿"
                        Telephony.Sms.MESSAGE_TYPE_OUTBOX -> "发件箱"
                        Telephony.Sms.MESSAGE_TYPE_FAILED -> "发送失败"
                        Telephony.Sms.MESSAGE_TYPE_QUEUED -> "排队中"
                        else -> "其他"
                    }
                    val shown = body.take(1000)
                    rows += "- [${fmt.format(Date(date))}] $type | $address：$shown" +
                        if (body.length > 1000) "…" else ""
                }
            }
        } catch (e: SecurityException) {
            throw PermissionRequiredException(
                DataPermissions.KEY_SMS,
                DataPermissions.deniedMessage(context, DataPermissions.KEY_SMS),
            )
        } catch (e: Exception) {
            throw ToolFailureException("读取短信失败：${e.message ?: "未知错误"}")
        }
        return buildString {
            append("最近 $days 天的短信（只读，最多显示 $limit 条，按时间倒序")
            if (keyword.isNotEmpty()) append("，关键词：$keyword")
            append("；短信可能包含验证码等敏感内容）：\n")
            if (rows.isEmpty()) {
                append("（没有找到短信）")
            } else {
                rows.forEach { append(it).append('\n') }
                if (truncated) append("（结果更多，已截断；可缩小关键词/天数或提高 limit，最大 100）")
            }
        }.trimEnd()
    }
}
