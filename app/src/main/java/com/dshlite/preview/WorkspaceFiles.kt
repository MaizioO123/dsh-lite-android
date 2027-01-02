package com.dshlite.preview

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** SAF import/export for the DSH workspace, plus Android share-sheet inbox. */
object WorkspaceFiles {
    /** True while the Projects screen imports files; Settings' data-op guard includes it. */
    @Volatile
    var importRunning: Boolean = false

    data class ImportResult(
        val imported: Int,
        val skipped: Int,
        val bytes: Long,
        val firstError: String? = null,
    )

    data class ExportResult(
        val files: Int,
        val skipped: Int,
        val directory: String,
    )

    fun importUris(
        context: Context,
        uris: List<Uri>,
        destination: File,
    ): ImportResult {
        if (!destination.isDirectory && !destination.mkdirs()) {
            throw IllegalStateException("无法创建目标目录")
        }
        var imported = 0
        var skipped = 0
        var bytes = 0L
        var firstError: String? = null
        for (uri in uris) {
            var target: File? = null
            try {
                val name = displayName(context, uri) ?: "imported-file"
                target = uniqueFile(destination, name)
                val count = context.contentResolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { output ->
                        val copied = input.copyTo(output, 256 * 1024)
                        copied.toLong()
                    }
                } ?: throw IllegalStateException("无法读取所选文件")
                imported++
                bytes += count
            } catch (e: Throwable) {
                runCatching { target?.delete() }
                skipped++
                if (firstError == null) firstError = e.message ?: e.javaClass.simpleName
            }
        }
        return ImportResult(imported, skipped, bytes, firstError)
    }

    @Suppress("DEPRECATION")
    fun importShared(context: Context, intent: Intent, inbox: File): ImportResult {
        val uris = ArrayList<Uri>()
        val clip = intent.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) }
        }
        if (uris.isEmpty()) {
            if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.addAll(it) }
            } else {
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.add(it) }
            }
        }
        var result = importUris(context, uris.distinct(), inbox)
        val text = sharedText(intent)
        if (text != null) {
            try {
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                val target = uniqueFile(inbox, "shared-$stamp.txt")
                target.writeText(text, Charsets.UTF_8)
                result = result.copy(
                    imported = result.imported + 1,
                    bytes = result.bytes + target.length(),
                )
            } catch (e: Throwable) {
                result = result.copy(
                    skipped = result.skipped + 1,
                    firstError = result.firstError ?: (e.message ?: e.javaClass.simpleName),
                )
            }
        }
        return result
    }

    /**
     * Export the whole workspace as ordinary files under a new timestamped
     * folder in the user-selected SAF tree. Symlinks are intentionally skipped
     * so nothing outside the workspace is copied to shared storage.
     */
    fun exportWorkspace(context: Context, treeUri: Uri, workspace: File): ExportResult {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IllegalStateException("无法访问所选导出目录")
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        var folderName = "dsh-lite-workspace-$stamp"
        var index = 1
        while (root.findFile(folderName) != null) {
            folderName = "dsh-lite-workspace-$stamp-${index++}"
        }
        val folder = root.createDirectory(folderName)
            ?: throw IllegalStateException("无法在所选目录中创建导出文件夹")
        val counts = intArrayOf(0, 0)
        if (workspace.isDirectory) {
            exportDirectory(context, workspace, folder, counts)
        }
        return ExportResult(counts[0], counts[1], folderName)
    }

    private fun exportDirectory(
        context: Context,
        source: File,
        destination: DocumentFile,
        counts: IntArray,
    ) {
        val children = source.listFiles()?.sortedBy { it.name }
            ?: throw IllegalStateException("无法读取工作区目录：${source.name}")
        for (child in children) {
            if (Files.isSymbolicLink(child.toPath())) {
                counts[1]++
                continue
            }
            val safeName = FileNames.sanitize(child.name).ifBlank { "file" }
            if (child.isDirectory) {
                val dir = destination.createDirectory(safeName)
                    ?: throw IllegalStateException("无法创建导出目录：$safeName")
                exportDirectory(context, child, dir, counts)
            } else if (child.isFile) {
                val mime = MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(child.extension.lowercase(Locale.US))
                    ?: "application/octet-stream"
                val doc = destination.createFile(mime, safeName)
                    ?: throw IllegalStateException("无法创建导出文件：$safeName")
                val output = context.contentResolver.openOutputStream(doc.uri, "w")
                    ?: throw IllegalStateException("无法写入导出文件：$safeName")
                output.use { out ->
                    child.inputStream().use { input -> input.copyTo(out, 256 * 1024) }
                }
                counts[0]++
            } else {
                counts[1]++
            }
        }
    }

    private fun sharedText(intent: Intent): String? {
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
        return when {
            text.isEmpty() && subject.isEmpty() -> null
            subject.isEmpty() -> text
            text.isEmpty() -> subject
            else -> "$subject\n\n$text"
        }
    }

    private fun displayName(context: Context, uri: Uri): String? {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0) return cursor.getString(index)
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    /** Reserve a non-conflicting name; sanitized names cannot escape [directory]. */
    @Synchronized
    fun uniqueFile(directory: File, rawName: String): File {
        val name = FileNames.sanitize(rawName).ifBlank { "file" }
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        var candidate = File(directory, name)
        var index = 1
        while (true) {
            if (candidate.parentFile?.canonicalFile != directory.canonicalFile) {
                throw IllegalStateException("文件名不合法")
            }
            if (!candidate.exists() && !Files.isSymbolicLink(candidate.toPath())) {
                if (runCatching { candidate.createNewFile() }.getOrDefault(false)) return candidate
            }
            candidate = File(directory, "$base-$index$extension")
            index++
            if (index > 10_000) throw IllegalStateException("同名文件过多：$name")
        }
    }
}
