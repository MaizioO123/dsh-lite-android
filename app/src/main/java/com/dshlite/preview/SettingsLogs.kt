package com.dshlite.preview

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Log viewers and audit-log export shared by the settings screen.
private val REQUEST_EXPORT_CONTROL_LOG = SettingsActivity.REQUEST_EXPORT_CONTROL_LOG

internal fun SettingsActivity.readControlLog(): String {
    val file = File(File(filesDir, "logs"), "control.log")
    return if (file.isFile) runCatching { file.readText() }.getOrDefault("") else ""
}

internal fun SettingsActivity.chooseControlLogTarget() {
    try {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(Intent.EXTRA_TITLE, "dsh-lite-control-log-$stamp.txt")
        }
        startActivityForResult(intent, REQUEST_EXPORT_CONTROL_LOG)
    } catch (e: Exception) {
        Toast.makeText(this, "无法打开文件选择器：${e.message}", Toast.LENGTH_LONG).show()
    }
}

internal fun SettingsActivity.readLog(): String {
    val file = File(File(filesDir, "logs"), "dsh.log")
    if (!file.isFile) return ""
    return runCatching { file.readText().takeLast(12000) }.getOrDefault("")
}

internal fun SettingsActivity.showLogDialog() {
    val text = readLog().ifBlank { "（暂无日志）" }
    AlertDialog.Builder(this)
        .setTitle("运行日志")
        .setMessage(text)
        .setPositiveButton("关闭", null)
        .setNeutralButton("复制") { _, _ -> copyLog(text) }
        .setNegativeButton("分享") { _, _ -> shareLog(text) }
        .show()
}

internal fun SettingsActivity.copyLog(text: String) {
    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("DSH Lite log", text))
    Toast.makeText(this, "日志已复制", Toast.LENGTH_SHORT).show()
}

internal fun SettingsActivity.shareLog(text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching { startActivity(Intent.createChooser(send, "分享日志")) }
        .onFailure { Toast.makeText(this, "无法打开分享", Toast.LENGTH_SHORT).show() }
}

internal fun SettingsActivity.showControlLogDialog() {
    val file = File(File(filesDir, "logs"), "control.log")
    val text = if (file.isFile) runCatching { file.readText().takeLast(12000) }.getOrDefault("") else ""
    AlertDialog.Builder(this)
        .setTitle("操控审计日志")
        .setMessage(text.ifBlank { "（暂无操控记录）" })
        .setPositiveButton("关闭", null)
        .setNeutralButton("复制") { _, _ -> copyLog(text) }
        .setNegativeButton("分享") { _, _ -> shareLog(text) }
        .show()
}
