package com.dshlite.preview

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Project folders under the existing workspace bind. The page only manages
 * directories and file imports; adding/removing Workspace records stays in
 * the official DSH UI, which owns workspace.json.
 */
@SuppressLint("SetTextI18n")
class ProjectsActivity : Activity() {
    private var darkTheme = false
    private lateinit var listContainer: LinearLayout
    private var registryState: Projects.Registry = Projects.Registry.Missing
    private var pendingImportName: String? = null

    private val bgColor: Int get() = if (darkTheme) Color.parseColor("#111318") else Color.WHITE
    private val fgColor: Int get() = if (darkTheme) Color.parseColor("#E6E8EC") else Color.BLACK
    private val subColor: Int get() = if (darkTheme) Color.parseColor("#A0A8B5") else Color.parseColor("#444444")
    private val rowColor: Int get() = if (darkTheme) Color.parseColor("#1B1F26") else Color.parseColor("#F2F4F7")

    override fun onCreate(savedInstanceState: Bundle?) {
        darkTheme = StartupTheme.isDark(this)
        setTheme(if (darkTheme) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(savedInstanceState)
        applyWindowTheme()
        buildUi()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun applyWindowTheme() {
        val bg = bgColor
        window.setBackgroundDrawable(ColorDrawable(bg))
        window.statusBarColor = bg
        window.navigationBarColor = bg
        var flags = window.decorView.systemUiVisibility
        flags = if (darkTheme) {
            flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        } else {
            flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.decorView.systemUiVisibility = flags
    }

    private fun buildUi() {
        val bg = bgColor
        val fg = fgColor
        val sub = subColor
        val root = ScrollView(this).apply { setBackgroundColor(bg) }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(32))
            setBackgroundColor(bg)
        }
        root.addView(column, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        column.addView(TextView(this).apply {
            text = "项目工作区"
            textSize = 22f
            setTextColor(fg)
        })
        column.addView(TextView(this).apply {
            text = "项目是 /root/workspace/projects 下的普通子目录，仍然使用现有的工作区、沙箱、备份与导出。" +
                "创建或导入后，在 DSH 官方 UI 侧栏点“添加项目 / Workspace”，选择对应路径；DSH 会自己创建和保存 Workspace 记录。\n\n" +
                "已加入 DSH Workspace 的项目请在官方 UI 中重命名标题；本页不会修改它的目录名。"
            textSize = 12f
            setTextColor(sub)
            setLineSpacing(0f, 1.25f)
            setPadding(0, dp(8), 0, dp(10))
        })
        column.addView(Button(this).apply {
            text = "新建项目"
            setOnClickListener { promptNewProject() }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        column.addView(listContainer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        setContentView(root)
    }

    private fun refresh() {
        val workspaceDir = UserData.workspaceDir(this)
        val dshDir = UserData.dshDir(this)
        registryState = Projects.registry(dshDir)
        val projects = Projects.list(workspaceDir, dshDir)
        listContainer.removeAllViews()
        if (registryState is Projects.Registry.Unreadable) {
            listContainer.addView(TextView(this).apply {
                text = "无法读取 workspace.json：项目是否已加入 DSH Workspace 目前未知，目录重命名已被禁用。"
                textSize = 12f
                setTextColor(Color.parseColor("#D9822B"))
                setPadding(0, 0, 0, dp(8))
            })
        }
        if (projects.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "还没有项目。点击“新建项目”创建第一个项目目录。"
                textSize = 14f
                setTextColor(subColor)
                setPadding(0, dp(8), 0, dp(8))
            })
            return
        }
        for (project in projects) {
            listContainer.addView(buildRow(project), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            })
        }
    }

    private fun buildRow(project: Projects.Info): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(rowColor)
        }
        row.addView(TextView(this).apply {
            text = project.name
            textSize = 16f
            setTextColor(fgColor)
        })
        val state = when {
            project.registered ->
                "DSH Workspace：" + (project.workspaceTitle ?: "（未命名）")
            registryState is Projects.Registry.Unreadable ->
                "已注册状态未知（workspace.json 不可读）"
            else -> "尚未添加到 DSH Workspace"
        }
        row.addView(TextView(this).apply {
            text = state
            textSize = 12f
            setTextColor(subColor)
            setPadding(0, dp(2), 0, dp(2))
        })
        row.addView(TextView(this).apply {
            text = project.guestPath
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(subColor)
            setPadding(0, 0, 0, dp(6))
        })
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun addButton(label: String, action: () -> Unit) {
            buttons.addView(Button(this).apply {
                text = label
                textSize = 12f
                isAllCaps = false
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        addButton("复制路径") { copyProjectPath(project) }
        addButton("导入文件") { chooseProjectImport(project) }
        addButton("重命名") { promptRename(project) }
        row.addView(buttons, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return row
    }

    private fun copyProjectPath(project: Projects.Info) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("project path", project.guestPath))
        Toast.makeText(this, "已复制：${project.guestPath}", Toast.LENGTH_SHORT).show()
    }

    private fun importing(): Boolean =
        WorkspaceFiles.importRunning || pendingImportName != null

    private fun promptNewProject() {
        if (importing()) {
            Toast.makeText(this, "有导入正在进行，请稍后再试", Toast.LENGTH_SHORT).show()
            return
        }
        val input = EditText(this).apply {
            hint = "项目名（中文、空格均可）"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("新建项目")
            .setMessage("将在 /root/workspace/projects 下创建目录。")
            .setView(input)
            .setPositiveButton("创建", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (importing()) {
                    Toast.makeText(this, "有导入正在进行，请稍后再试", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val name = input.text.toString()
                val error = Projects.validateName(name)
                if (error != null) {
                    input.error = error
                    return@setOnClickListener
                }
                try {
                    UserData.ensureMigrated(this)
                    val info = Projects.create(UserData.workspaceDir(this), UserData.dshDir(this), name)
                    dialog.dismiss()
                    showCreatedDialog(info)
                    refresh()
                } catch (e: Throwable) {
                    input.error = e.message ?: "创建失败"
                }
            }
        }
        dialog.show()
    }

    private fun showCreatedDialog(info: Projects.Info) {
        AlertDialog.Builder(this)
            .setTitle("项目已创建")
            .setMessage(
                "目录：${info.guestPath}\n\n" +
                    "在 DSH 官方 UI 侧栏 → 添加项目 / Workspace → 选择该路径（或复制路径后添加）。"
            )
            .setPositiveButton("好", null)
            .setNeutralButton("复制路径") { _, _ -> copyProjectPath(info) }
            .show()
    }

    private fun promptRename(project: Projects.Info) {
        if (project.registered) {
            AlertDialog.Builder(this)
                .setTitle("请在官方 UI 重命名")
                .setMessage("该项目已添加到 DSH Workspace（${project.workspaceTitle ?: "未命名"}）。\n\n" +
                    "请到官方 UI 中重命名项目标题。设置页不会修改已注册项目的目录名，以免 Workspace 找不到目录。")
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        if (registryState is Projects.Registry.Unreadable) {
            AlertDialog.Builder(this)
                .setTitle("暂时不能重命名")
                .setMessage("无法读取 workspace.json，不能确认该项目是否已被 DSH Workspace 引用。为避免破坏已有 Workspace，已禁用目录重命名。")
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        val input = EditText(this).apply {
            setText(project.name)
            setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("重命名项目目录")
            .setMessage("只修改尚未添加到 DSH Workspace 的项目目录名；不会改动会话或 Workspace 记录。")
            .setView(input)
            .setPositiveButton("重命名", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (importing()) {
                    Toast.makeText(this, "有导入正在进行，请稍后再试", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val newName = input.text.toString()
                val error = Projects.validateName(newName)
                if (error != null) {
                    input.error = error
                    return@setOnClickListener
                }
                try {
                    Projects.rename(UserData.workspaceDir(this), UserData.dshDir(this), project.name, newName)
                    dialog.dismiss()
                    Toast.makeText(this, "已重命名为 ${newName.trim()}", Toast.LENGTH_SHORT).show()
                    refresh()
                } catch (e: Throwable) {
                    input.error = e.message ?: "重命名失败"
                }
            }
        }
        dialog.show()
    }

    private fun chooseProjectImport(project: Projects.Info) {
        if (importing()) {
            Toast.makeText(this, "有导入正在进行，请稍后再试", Toast.LENGTH_SHORT).show()
            return
        }
        pendingImportName = project.name
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            startActivityForResult(intent, REQUEST_IMPORT_PROJECT)
        } catch (e: Exception) {
            pendingImportName = null
            Toast.makeText(this, "无法打开文件选择器：${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
        }
    }

    private fun selectedImportUris(data: Intent?): List<Uri> {
        val result = ArrayList<Uri>()
        val clip = data?.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { result.add(it) }
        }
        data?.data?.let { if (result.isEmpty()) result.add(it) }
        return result.distinct()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_IMPORT_PROJECT) return
        val name = pendingImportName
        pendingImportName = null
        if (name == null) return
        if (resultCode != RESULT_OK) {
            Toast.makeText(this, "已取消导入", Toast.LENGTH_SHORT).show()
            return
        }
        val uris = selectedImportUris(data)
        if (uris.isEmpty()) {
            Toast.makeText(this, "没有选择文件", Toast.LENGTH_SHORT).show()
            return
        }
        if (WorkspaceFiles.importRunning) {
            Toast.makeText(this, "已有导入正在进行，请稍后再试", Toast.LENGTH_SHORT).show()
            return
        }
        WorkspaceFiles.importRunning = true
        Thread({
            var message: String
            try {
                UserData.ensureMigrated(this)
                val target = File(Projects.rootDir(UserData.workspaceDir(this)), name)
                if (!Files.isDirectory(target.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    throw IllegalStateException("项目目录不存在：$name")
                }
                val result = WorkspaceFiles.importUris(this, uris, target)
                message = "已导入到项目 $name：${result.imported} 个文件" +
                    if (result.skipped > 0) "，跳过 ${result.skipped} 个" +
                        (result.firstError?.let { "（$it）" } ?: "") else ""
            } catch (e: Throwable) {
                message = "导入项目失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                WorkspaceFiles.importRunning = false
            }
            runOnUiThread {
                if (!isFinishing) {
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    refresh()
                }
            }
        }, "dsh-project-import").start()
    }

    companion object {
        private const val REQUEST_IMPORT_PROJECT = 2001
    }
}
