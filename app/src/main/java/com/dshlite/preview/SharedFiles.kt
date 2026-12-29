package com.dshlite.preview

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Read-only access to a single folder the user picked with the system
 * Storage Access Framework picker. No broad storage permission is requested.
 */
object SharedFiles {
    private const val KEY_TREE = "saf_tree_uri"
    private val TEXT_EXTENSIONS = setOf(
        "txt", "md", "markdown", "json", "csv", "tsv", "xml", "yml", "yaml",
        "log", "ini", "conf", "cfg", "js", "ts", "jsonl", "html", "htm", "css",
        "java", "kt", "kts", "py", "sh", "bat", "sql", "toml",
    )
    private val TEXT_MIMES = setOf(
        "application/json", "application/xml", "application/javascript",
        "application/x-yaml", "application/yaml", "application/csv", "application/x-sh",
    )

    fun treeUri(context: Context): Uri? {
        val raw = context.getSharedPreferences(DataPermissions.PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TREE, null) ?: return null
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        val persisted = context.contentResolver.persistedUriPermissions
            .any { it.uri == uri && it.isReadPermission }
        return if (persisted) uri else null
    }

    fun setTree(context: Context, uri: Uri): Boolean {
        return try {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            context.getSharedPreferences(DataPermissions.PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_TREE, uri.toString()).apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun clearTree(context: Context) {
        val prefs = context.getSharedPreferences(DataPermissions.PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_TREE, null)
        if (raw != null) {
            val uri = runCatching { Uri.parse(raw) }.getOrNull()
            if (uri != null) {
                runCatching {
                    context.contentResolver.releasePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
        }
        prefs.edit().remove(KEY_TREE).apply()
    }

    fun displayName(context: Context): String? {
        val tree = treeUri(context) ?: return null
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        return queryDocument(context, uri)?.name
            ?: tree.lastPathSegment?.substringAfterLast(':')?.ifBlank { null }
    }

    fun query(context: Context, args: JSONObject): String {
        val tree = treeUri(context)
            ?: throw PermissionRequiredException(
                DataPermissions.KEY_SHARED_FILES,
                DataPermissions.deniedMessage(context, DataPermissions.KEY_SHARED_FILES),
            )
        return when (args.optString("action", "list").lowercase(Locale.ROOT)) {
            "list" -> list(context, tree, args)
            "read" -> read(context, tree, args)
            else -> throw ToolFailureException("action 只支持 \"list\"（列出目录）或 \"read\"（读取文本文件）")
        }
    }

    private data class DocEntry(
        val id: String,
        val name: String,
        val mime: String?,
        val size: Long,
        val modified: Long,
    )

    private fun list(context: Context, tree: Uri, args: JSONObject): String {
        val path = cleanPath(args.optString("path", ""))
        val keyword = args.optString("query", "").trim().lowercase(Locale.ROOT)
        val limit = args.optInt("limit", 100).coerceIn(1, 200)
        val parentId = resolveId(context, tree, path)
            ?: throw ToolFailureException("目录不存在：$path")
        val entries = children(context, tree, parentId)
            .filter { keyword.isEmpty() || it.name.lowercase(Locale.ROOT).contains(keyword) }
            .sortedWith(
                compareBy<DocEntry> { it.mime != DocumentsContract.Document.MIME_TYPE_DIR }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            )
        val shown = entries.take(limit)
        val rootName = displayName(context) ?: "已选目录"
        return buildString {
            append("目录：").append(rootName)
            if (path.isNotEmpty()) append(" / ").append(path)
            append("（只读）\n")
            append("匹配 ").append(entries.size).append(" 项，显示前 ").append(shown.size).append(" 项\n")
            if (shown.isEmpty()) append("（空目录或没有匹配项）\n")
            shown.forEach { entry ->
                val isDir = entry.mime == DocumentsContract.Document.MIME_TYPE_DIR
                if (isDir) {
                    append("- [目录] ").append(entry.name)
                } else {
                    append("- [文件] ").append(entry.name)
                    if (entry.size >= 0) append("  ").append(formatSize(entry.size))
                }
                if (entry.modified > 0) append("  ").append(formatTime(entry.modified))
                append('\n')
            }
            if (entries.size > shown.size) {
                append("（其余 ${entries.size - shown.size} 项未显示，可用 query 过滤或提高 limit，最大 200）")
            }
        }.trimEnd()
    }

    private fun read(context: Context, tree: Uri, args: JSONObject): String {
        val path = cleanPath(args.optString("path", ""))
        if (path.isEmpty()) throw ToolFailureException("请用 path 指定要读取的文件，例如 \"notes/todo.md\"")
        val maxChars = args.optInt("max_chars", 20000).coerceIn(1000, 100000)
        val entry = resolve(context, tree, path)
            ?: throw ToolFailureException("文件不存在：$path")
        if (entry.mime == DocumentsContract.Document.MIME_TYPE_DIR) {
            throw ToolFailureException("$path 是目录；请用 action=list 列出目录内容")
        }
        if (entry.size > 2_000_000) {
            throw ToolFailureException("文件过大（${formatSize(entry.size)}），只支持读取 2 MB 以内的文本文件")
        }
        if (!looksTextual(entry)) {
            throw ToolFailureException("只支持读取文本文件；$path 的类型是 ${entry.mime ?: "未知"}")
        }
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, entry.id)
        val maxBytes = maxChars * 4
        val bytes = ByteArrayOutputStream()
        var truncated = false
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(8192)
            while (bytes.size() < maxBytes) {
                val n = input.read(buf, 0, minOf(buf.size, maxBytes - bytes.size()))
                if (n <= 0) break
                bytes.write(buf, 0, n)
            }
            if (input.read() >= 0) truncated = true
        } ?: throw ToolFailureException("无法打开文件：$path")
        val raw = bytes.toByteArray()
        if (raw.any { it == 0.toByte() }) {
            throw ToolFailureException("$path 看起来是二进制文件，无法按文本读取")
        }
        val text = String(raw, Charsets.UTF_8)
        return buildString {
            append("文件：").append(path).append("（只读，${entry.mime ?: "未知类型"}）\n")
            append("---- 内容开始 ----\n")
            append(text)
            if (text.length > maxChars) append("\n…（已截断到 $maxChars 字符）")
            else if (truncated) append("\n…（内容过长，已截断）")
            append("\n---- 内容结束 ----")
        }
    }

    private fun looksTextual(entry: DocEntry): Boolean {
        val mime = entry.mime?.lowercase(Locale.ROOT).orEmpty()
        if (mime.startsWith("text/")) return true
        if (mime in TEXT_MIMES) return true
        if (mime == "application/octet-stream" || mime.isEmpty()) {
            val ext = entry.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            return ext in TEXT_EXTENSIONS
        }
        val ext = entry.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in TEXT_EXTENSIONS
    }

    private fun cleanPath(raw: String): String {
        val parts = raw.trim().split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.any { it == ".." }) throw ToolFailureException("路径不允许包含 ..")
        return parts.joinToString("/")
    }

    private fun resolveId(context: Context, tree: Uri, path: String): String? {
        if (path.isEmpty()) return DocumentsContract.getTreeDocumentId(tree)
        return resolve(context, tree, path)?.id
    }

    private fun resolve(context: Context, tree: Uri, path: String): DocEntry? {
        var currentId = DocumentsContract.getTreeDocumentId(tree)
        var result: DocEntry? = null
        val parts = path.split('/').filter { it.isNotEmpty() }
        for (part in parts) {
            val child = children(context, tree, currentId).firstOrNull { it.name == part } ?: return null
            currentId = child.id
            result = child
        }
        return result
    }

    private fun children(context: Context, tree: Uri, parentId: String): List<DocEntry> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val out = ArrayList<DocEntry>()
        try {
            context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    out += DocEntry(
                        id = c.getString(0),
                        name = c.getString(1) ?: "(未命名)",
                        mime = if (c.isNull(2)) null else c.getString(2),
                        size = if (c.isNull(3)) -1L else c.getLong(3),
                        modified = if (c.isNull(4)) 0L else c.getLong(4),
                    )
                }
            }
        } catch (e: SecurityException) {
            throw ToolFailureException("目录授权已失效，请到 DSH Lite 设置 → 数据权限 重新选择目录")
        }
        return out
    }

    private fun queryDocument(context: Context, uri: Uri): DocEntry? {
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        return try {
            context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return null
                DocEntry(
                    id = c.getString(0),
                    name = c.getString(1) ?: "(未命名)",
                    mime = if (c.isNull(2)) null else c.getString(2),
                    size = if (c.isNull(3)) -1L else c.getLong(3),
                    modified = if (c.isNull(4)) 0L else c.getLong(4),
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    }

    private fun formatTime(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
}
