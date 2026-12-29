package com.dshlite.preview

import android.content.Context
import android.provider.MediaStore
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Lists recent image metadata from MediaStore. Read-only, no image bytes. */
object PhotosReader {
    private data class PhotoEntry(
        val name: String,
        val time: Long,
        val width: Int,
        val height: Int,
        val size: Long,
        val mime: String,
    )

    fun query(context: Context, args: JSONObject): String {
        if (!DataPermissions.isGranted(context, DataPermissions.KEY_PHOTOS)) {
            throw PermissionRequiredException(
                DataPermissions.KEY_PHOTOS,
                DataPermissions.deniedMessage(context, DataPermissions.KEY_PHOTOS),
            )
        }
        val days = args.optInt("days", 30).coerceIn(1, 365)
        val limit = args.optInt("limit", 20).coerceIn(1, 100)
        val keyword = args.optString("query", "").trim()
        val sinceSeconds = System.currentTimeMillis() / 1000 - days.toLong() * 86400L
        val projection = arrayOf(
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.MIME_TYPE,
        )
        val selection = StringBuilder("${MediaStore.Images.Media.DATE_ADDED} >= ?")
        val selectionArgs = ArrayList<String>().apply { add(sinceSeconds.toString()) }
        if (keyword.isNotEmpty()) {
            selection.append(" AND ${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?")
            selectionArgs.add("%$keyword%")
        }
        val sort = "${MediaStore.Images.Media.DATE_ADDED} DESC"
        val photos = ArrayList<PhotoEntry>()
        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection.toString(),
                selectionArgs.toTypedArray(),
                sort,
            )?.use { c ->
                while (c.moveToNext() && photos.size < limit) {
                    val taken = if (c.isNull(1)) 0L else c.getLong(1)
                    val added = if (c.isNull(2)) 0L else c.getLong(2) * 1000
                    photos += PhotoEntry(
                        name = c.getString(0) ?: "(未命名)",
                        time = if (taken > 0) taken else added,
                        width = if (c.isNull(3)) 0 else c.getInt(3),
                        height = if (c.isNull(4)) 0 else c.getInt(4),
                        size = if (c.isNull(5)) -1L else c.getLong(5),
                        mime = c.getString(6) ?: "?",
                    )
                }
            }
        } catch (e: SecurityException) {
            throw PermissionRequiredException(
                DataPermissions.KEY_PHOTOS,
                DataPermissions.deniedMessage(context, DataPermissions.KEY_PHOTOS),
            )
        }
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        return buildString {
            append("最近 $days 天的相册图片（仅元数据，不读取图片内容；按添加时间倒序，最多显示 $limit 张）")
            if (keyword.isNotEmpty()) append("，文件名包含“$keyword”")
            append("：\n")
            if (photos.isEmpty()) {
                append("（没有找到可读取的图片：相册为空、未授权，或系统限制了访问）")
                return@buildString
            }
            photos.forEach { p ->
                append("- ${p.name} | ${fmt.format(Date(p.time))} | ")
                append(if (p.width > 0 && p.height > 0) "${p.width}x${p.height}" else "分辨率未知")
                if (p.size >= 0) append(" | ${formatSize(p.size)}")
                append(" | ${p.mime}\n")
            }
        }.trimEnd()
    }

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    }
}
