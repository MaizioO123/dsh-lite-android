package com.dshlite.preview

import android.content.Context
import android.provider.ContactsContract
import org.json.JSONObject

/** Searches contacts by name or number. Requires READ_CONTACTS. */
object ContactsReader {
    fun query(context: Context, args: JSONObject): String {
        val keyword = args.optString("query", "").trim()
        if (keyword.isEmpty()) {
            throw ToolFailureException(
                "请提供 query（姓名或号码关键词）；为避免全量导出，联系人工具不支持无关键词列出全部联系人。"
            )
        }
        val limit = args.optInt("limit", 20).coerceIn(1, 100)
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.LABEL,
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? OR " +
            "${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?"
        val selectionArgs = arrayOf("%$keyword%", "%$keyword%")
        val sort = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
        val rows = ArrayList<String>()
        var truncated = false
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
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
                    val name = c.getString(0) ?: "(未命名)"
                    val number = c.getString(1) ?: ""
                    val type = c.getInt(2)
                    val label = c.getString(3)
                    val typeLabel = ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                        context.resources, type, label
                    ).toString()
                    rows += "- $name：$number（$typeLabel）"
                }
            }
        } catch (e: SecurityException) {
            throw PermissionRequiredException(
                DataPermissions.KEY_CONTACTS,
                DataPermissions.deniedMessage(context, DataPermissions.KEY_CONTACTS),
            )
        }
        if (rows.isEmpty()) return "没有找到包含“$keyword”的联系人。"
        return buildString {
            append("联系人搜索（只读，关键词：$keyword，最多显示 $limit 条）：\n")
            rows.forEach { append(it).append('\n') }
            if (truncated) append("（结果更多，已截断；可缩小关键词或提高 limit，最大 100）")
        }.trimEnd()
    }
}
