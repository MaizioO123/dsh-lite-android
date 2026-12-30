package com.dshlite.preview

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// User-data backup/restore and workspace file import/export UI, split from
// SettingsActivity to keep the Activity focused on lifecycle and runtime ops.
private val OP_BACKUP = SettingsActivity.OP_BACKUP
private val OP_RESTORE = SettingsActivity.OP_RESTORE
private val REQUEST_EXPORT_BACKUP = SettingsActivity.REQUEST_EXPORT_BACKUP
private val REQUEST_IMPORT_BACKUP = SettingsActivity.REQUEST_IMPORT_BACKUP
private val REQUEST_IMPORT_WORKSPACE = SettingsActivity.REQUEST_IMPORT_WORKSPACE
private val REQUEST_EXPORT_WORKSPACE = SettingsActivity.REQUEST_EXPORT_WORKSPACE

internal fun SettingsActivity.chooseWorkspaceImport() {
    if (isDataBusy()) return
    try {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(intent, REQUEST_IMPORT_WORKSPACE)
    } catch (e: Exception) {
        Toast.makeText(this, "无法打开文件选择器：${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
    }
}

internal fun SettingsActivity.confirmWorkspaceExport() {
    if (isDataBusy()) return
    AlertDialog.Builder(this)
        .setTitle("导出工作区文件")
        .setMessage("将把 /root/workspace 中的普通文件和目录导出到所选目录下新建的时间戳文件夹；符号链接会被跳过，不会导出工作区之外的内容。继续吗？")
        .setPositiveButton("选择目录") { _, _ -> chooseWorkspaceExport() }
        .setNegativeButton("取消", null)
        .show()
}

internal fun SettingsActivity.chooseWorkspaceExport() {
    if (isDataBusy()) return
    try {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
        }
        startActivityForResult(intent, REQUEST_EXPORT_WORKSPACE)
    } catch (e: Exception) {
        Toast.makeText(this, "无法打开目录选择器：${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
    }
}

internal fun SettingsActivity.selectedUris(data: Intent?): List<Uri> {
    val result = ArrayList<Uri>()
    val clip = data?.clipData
    if (clip != null) {
        for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { result.add(it) }
    }
    data?.data?.let { if (result.isEmpty()) result.add(it) }
    return result.distinct()
}

internal fun SettingsActivity.startWorkspaceImport(uris: List<Uri>) {
    if (uris.isEmpty() || isDataBusy()) return
    workspaceOpRunning = true
    Thread({
        var message: String
        try {
            UserData.ensureMigrated(this)
            val result = WorkspaceFiles.importUris(this, uris, UserData.workspaceDir(this))
            message = "已导入到工作区：${result.imported} 个文件" +
                if (result.skipped > 0) "，跳过 ${result.skipped} 个" +
                    (result.firstError?.let { "（$it）" } ?: "") else ""
        } catch (e: Throwable) {
            message = "导入工作区失败：${e.message ?: e.javaClass.simpleName}"
        } finally {
            workspaceOpRunning = false
        }
        runOnUiThread {
            if (!isFinishing) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }, "dsh-workspace-import").start()
}

internal fun SettingsActivity.startWorkspaceExport(treeUri: Uri) {
    if (isDataBusy()) return
    workspaceOpRunning = true
    Thread({
        var message: String
        try {
            UserData.ensureMigrated(this)
            val result = WorkspaceFiles.exportWorkspace(this, treeUri, UserData.workspaceDir(this))
            message = "已导出工作区：${result.files} 个文件到 ${result.directory}" +
                if (result.skipped > 0) "，跳过 ${result.skipped} 个符号链接/特殊项" else ""
        } catch (e: Throwable) {
            message = "导出工作区失败：${e.message ?: e.javaClass.simpleName}"
        } finally {
            workspaceOpRunning = false
        }
        runOnUiThread {
            if (!isFinishing) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }, "dsh-workspace-export").start()
}

internal fun SettingsActivity.confirmBackup() {
    if (isDataBusy()) return
    AlertDialog.Builder(this)
        .setTitle("备份用户数据")
        .setMessage("将打包 DSH 配置、登录凭据、会话和 /root/workspace，保存为你选择位置的文件。\n\n推荐使用口令加密：恢复时必须输入正确口令；口令不会保存在 App 中，忘记后无法找回。\n\n明文 ZIP 不加密，可能泄露 API Key 与会话内容；请只在可信位置保存，或选择加密备份。\n\n备份前会停止引擎，完成后按原状态启动。")
        .setPositiveButton("加密备份（推荐）") { _, _ -> promptBackupPassword() }
        .setNeutralButton("明文 ZIP") { _, _ -> startBackupFlow(encrypted = false, password = null) }
        .setNegativeButton("取消", null)
        .show()
}

internal fun SettingsActivity.promptBackupPassword() {
    if (isDataBusy()) return
    val column = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(8), dp(24), 0)
    }
    val password = EditText(this).apply {
        hint = "备份口令（至少 ${BackupCrypto.MIN_PASSWORD_CHARS} 个字符）"
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        setSingleLine()
    }
    val confirm = EditText(this).apply {
        hint = "再次输入口令"
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        setSingleLine()
    }
    column.addView(password, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    column.addView(confirm, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(8)
    })
    val dialog = AlertDialog.Builder(this)
        .setTitle("设置备份口令")
        .setMessage("口令不会保存在 App 中；忘记口令将无法恢复这个备份。")
        .setView(column)
        .setPositiveButton("继续", null)
        .setNegativeButton("取消", null)
        .create()
    dialog.setOnShowListener {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val first = password.text.toString()
            val second = confirm.text.toString()
            if (first.length < BackupCrypto.MIN_PASSWORD_CHARS) {
                password.error = "口令至少 ${BackupCrypto.MIN_PASSWORD_CHARS} 个字符"
                return@setOnClickListener
            }
            if (first != second) {
                confirm.error = "两次输入不一致"
                return@setOnClickListener
            }
            password.text?.clear()
            confirm.text?.clear()
            dialog.dismiss()
            startBackupFlow(encrypted = true, password = first)
        }
    }
    dialog.show()
}

internal fun SettingsActivity.confirmRestore() {
    if (isDataBusy()) return
    AlertDialog.Builder(this)
        .setTitle("恢复用户数据")
        .setMessage("将先读取所选备份并显示内容预览，再选择恢复范围：全部、仅登录与设置，或仅工作区。\n\n恢复前会停止引擎；建议先备份当前数据。备份可能包含 API Key 与会话内容：加密备份在选择文件后要求输入口令；旧版明文 ZIP 不加密，请确认来源可信。若文件校验失败或口令错误，当前数据不会被改动。继续吗？")
        .setPositiveButton("选择备份文件") { _, _ -> startRestoreFlow() }
        .setNegativeButton("取消", null)
        .show()
}

internal fun SettingsActivity.startBackupFlow(encrypted: Boolean, password: String?) {
    if (isDataBusy()) return
    pendingBackupPassword = password
    dataOp = OP_BACKUP
    dataOpRestart = engineActive()
    waitingForRestart = false
    beginDataStop("正在停止引擎以备份用户数据…") {
        try {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                if (encrypted) {
                    type = "application/octet-stream"
                    putExtra(Intent.EXTRA_TITLE, "dsh-lite-backup-$stamp.dshenc")
                } else {
                    type = "application/zip"
                    putExtra(Intent.EXTRA_TITLE, "dsh-lite-backup-$stamp.zip")
                }
            }
            startActivityForResult(intent, REQUEST_EXPORT_BACKUP)
        } catch (e: Exception) {
            finishDataOp("无法打开文件选择器：${e.message ?: e.javaClass.simpleName}", true)
        }
    }
}

internal fun SettingsActivity.startRestoreFlow() {
    if (isDataBusy()) return
    dataOp = OP_RESTORE
    dataOpRestart = engineActive()
    waitingForRestart = false
    beginDataStop("正在停止引擎以恢复用户数据…") {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            startActivityForResult(intent, REQUEST_IMPORT_BACKUP)
        } catch (e: Exception) {
            finishDataOp("无法打开文件选择器：${e.message ?: e.javaClass.simpleName}", true)
        }
    }
}

internal fun SettingsActivity.runBackupExport(uri: Uri) {
    val password = pendingBackupPassword
    pendingBackupPassword = null
    Thread({
        var passwordChars: CharArray? = null
        try {
            EngineState.phase = "installing"
            EngineState.status = if (password != null) "正在加密并备份用户数据…" else "正在备份用户数据…"
            val output = contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("无法写入所选文件")
            val info = output.use { out ->
                val target = if (password == null) {
                    out
                } else {
                    val chars = password.toCharArray()
                    passwordChars = chars
                    BackupCrypto.encryptingStream(out, chars)
                }
                DataBackup.export(this, target, UserData.rootDir(this))
            }
            val restart = dataOpRestart
            var message = "用户数据已备份：${info.entries} 个文件、${info.symlinks} 个符号链接"
            if (info.dereferenced > 0) message += "，已展开 ${info.dereferenced} 个外部链接为文件"
            if (info.skippedDangling > 0) message += "，跳过 ${info.skippedDangling} 个已失效的外部链接"
            message += if (password != null) "（已加密，请牢记口令）" else "（未加密，请妥善保管）"
            finishDataOp(message + if (restart) "，正在启动引擎…" else "")
        } catch (e: Throwable) {
            finishDataOp("备份失败：${e.message ?: e.javaClass.simpleName}", true)
        } finally {
            passwordChars?.fill('\u0000')
        }
    }, "dsh-backup").start()
}

internal fun SettingsActivity.prepareBackupRestore(uri: Uri) {
    Thread({
        var temp: File? = null
        try {
            EngineState.phase = "installing"
            EngineState.status = "正在读取备份文件…"
            temp = SafFiles.copyToTemp(this, uri, "dsh-backup-restore-")
            val backupFile = temp
            runOnUiThread {
                if (isFinishing || dataOp != OP_RESTORE) {
                    runCatching { backupFile.delete() }
                    if (isFinishing) finishDataOp("已取消恢复")
                    return@runOnUiThread
                }
                dataOpTemp = backupFile
                if (BackupCrypto.isEncrypted(backupFile)) {
                    promptRestorePassword(backupFile)
                } else {
                    prepareRestorePreview(backupFile)
                }
            }
        } catch (e: Throwable) {
            runCatching { temp?.delete() }
            finishDataOp("恢复失败：${e.message ?: e.javaClass.simpleName}", true)
        }
    }, "dsh-backup-copy").start()
}

internal fun SettingsActivity.promptRestorePassword(file: File, errorMessage: String? = null) {
    if (dataOp != OP_RESTORE) return
    val input = EditText(this).apply {
        hint = "备份口令"
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        setSingleLine()
    }
    val message = buildString {
        if (errorMessage != null) append(errorMessage).append("\n\n")
        append("请输入创建此加密备份时设置的口令。口令只用于本次恢复；错误口令不会修改当前数据。")
    }
    val dialog = AlertDialog.Builder(this)
        .setTitle("输入备份口令")
        .setMessage(message)
        .setView(input)
        .setPositiveButton("恢复", null)
        .setNegativeButton("取消") { _, _ -> finishDataOp("已取消恢复") }
        .setOnCancelListener { if (dataOp == OP_RESTORE) finishDataOp("已取消恢复") }
        .create()
    dialog.setOnShowListener {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = input.text.toString()
            if (value.isEmpty()) {
                input.error = "请输入口令"
                return@setOnClickListener
            }
            input.text?.clear()
            dialog.dismiss()
            decryptBackupForPreview(file, value)
        }
    }
    dialog.show()
}

internal fun SettingsActivity.decryptBackupForPreview(encrypted: File, password: String) {
    Thread({
        var decrypted: File? = null
        try {
            EngineState.phase = "installing"
            EngineState.status = "正在解密备份…"
            val temp = File.createTempFile("dsh-backup-decrypted-", ".zip", cacheDir)
            decrypted = temp
            val chars = password.toCharArray()
            try {
                BackupCrypto.decryptFile(encrypted, temp, chars)
            } finally {
                chars.fill('\u0000')
            }
            val plain = temp
            runOnUiThread {
                if (isFinishing || dataOp != OP_RESTORE) {
                    runCatching { plain.delete() }
                    if (isFinishing) finishDataOp("已取消恢复")
                    return@runOnUiThread
                }
                val old = dataOpTemp
                dataOpTemp = plain
                if (old != null && old != plain) runCatching { old.delete() }
                prepareRestorePreview(plain)
            }
        } catch (e: BackupCrypto.BackupPasswordException) {
            runCatching { decrypted?.delete() }
            runOnUiThread {
                if (dataOp == OP_RESTORE && !isFinishing) {
                    promptRestorePassword(encrypted, "口令错误或备份已损坏，请重试。")
                } else {
                    finishDataOp("恢复失败：${e.message ?: "口令错误"}", true)
                }
            }
        } catch (e: Throwable) {
            runCatching { decrypted?.delete() }
            finishDataOp("恢复失败：${e.message ?: e.javaClass.simpleName}", true)
        }
    }, "dsh-backup-decrypt").start()
}

internal fun SettingsActivity.prepareRestorePreview(zipFile: File) {
    Thread({
        try {
            val preview = DataBackup.inspect(zipFile)
            runOnUiThread {
                if (isFinishing) {
                    finishDataOp("已取消恢复")
                } else if (dataOp == OP_RESTORE) {
                    showRestorePreview(zipFile, preview)
                }
            }
        } catch (e: Throwable) {
            finishDataOp("备份预览失败：${e.message ?: e.javaClass.simpleName}", true)
        }
    }, "dsh-backup-inspect").start()
}

internal fun SettingsActivity.showRestorePreview(zipFile: File, preview: DataBackup.Preview) {
    if (dataOp != OP_RESTORE) return
    val scopes = ArrayList<DataBackup.RestoreScope>()
    val labels = ArrayList<String>()
    scopes.add(DataBackup.RestoreScope.ALL)
    labels.add("全部恢复（会替换当前登录/设置、会话与工作区）")
    if (preview.settingsFiles > 0) {
        scopes.add(DataBackup.RestoreScope.SETTINGS_LOGIN)
        labels.add("仅恢复登录与设置（保留当前会话与工作区）")
    }
    if (preview.workspaceFiles > 0) {
        scopes.add(DataBackup.RestoreScope.WORKSPACE)
        labels.add("仅恢复工作区（保留登录、设置与会话）")
    }
    val message = buildString {
        append("创建时间：").append(preview.createdAt.ifBlank { "未知" }).append('\n')
        append("App 版本：").append(preview.appVersion.ifBlank { "未知" }).append('\n')
        append("文件：").append(preview.files).append("，目录：").append(preview.directories).append('\n')
        append("登录/设置文件：").append(preview.settingsFiles)
        if (preview.hasCredentials) append("（含凭据）")
        append("；工作区文件：").append(preview.workspaceFiles)
        append("；会话文件：").append(preview.sessionFiles).append("\n\n")
        append("仅登录与设置：替换 .credentials.yaml、.anonymous-user-id 和 profiles，保留会话与工作区。\n")
        append("仅工作区：替换 workspace，保留登录、设置和会话。\n")
        append("全部恢复：用备份替换当前全部用户数据。")
    }
    var selected = 0
    val content = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(8), dp(24), 0)
    }
    content.addView(TextView(this).apply {
        text = message
        textSize = 14f
        setLineSpacing(0f, 1.2f)
    })
    val group = RadioGroup(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(10), 0, 0)
    }
    for ((index, label) in labels.withIndex()) {
        group.addView(RadioButton(this).apply {
            id = View.generateViewId()
            text = label
            textSize = 14f
            isChecked = index == 0
            setPadding(0, dp(5), 0, dp(5))
            setOnClickListener { selected = index }
        })
    }
    content.addView(group)
    val scroller = ScrollView(this).apply {
        addView(content, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    val dialog = AlertDialog.Builder(this)
        .setTitle("备份预览与恢复范围")
        .setView(scroller)
        .setPositiveButton("恢复所选范围", null)
        .setNegativeButton("取消") { _, _ -> finishDataOp("已取消恢复") }
        .setOnCancelListener { if (dataOp == OP_RESTORE) finishDataOp("已取消恢复") }
        .create()
    dialog.setOnShowListener {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            dialog.dismiss()
            runRestoreScope(zipFile, scopes[selected])
        }
    }
    dialog.show()
}

internal fun SettingsActivity.runRestoreScope(zipFile: File, scope: DataBackup.RestoreScope) {
    Thread({
        try {
            EngineState.phase = "installing"
            EngineState.status = "正在恢复用户数据…"
            val info = DataBackup.restoreScoped(zipFile, UserData.rootDir(this), scope) { count ->
                EngineState.status = "正在恢复用户数据… 已处理 $count 个文件"
            }
            UserData.ensureMigrated(this)
            val restart = dataOpRestart
            val label = when (scope) {
                DataBackup.RestoreScope.ALL -> "全部"
                DataBackup.RestoreScope.SETTINGS_LOGIN -> "仅登录与设置"
                DataBackup.RestoreScope.WORKSPACE -> "仅工作区"
            }
            finishDataOp(
                "用户数据已恢复（$label）：${info.entries} 个文件、${info.symlinks} 个符号链接" +
                    if (restart) "，正在启动引擎…" else "，点击启动引擎后生效"
            )
        } catch (e: Throwable) {
            finishDataOp("恢复失败：${e.message ?: e.javaClass.simpleName}", true)
        }
    }, "dsh-backup-restore").start()
}
