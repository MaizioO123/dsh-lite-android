package com.dshlite.preview

import android.app.AlertDialog
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

// In-app "repair ungrouped sessions" flow, split from SettingsActivity to keep
// the Activity focused on lifecycle and runtime operations.
private val OP_REPAIR = SettingsActivity.OP_REPAIR

internal fun SettingsActivity.confirmWorkspaceRepair() {
    if (isDataBusy()) return
    AlertDialog.Builder(this)
        .setTitle("修复未分组会话")
        .setMessage(
            "扫描会话日志，把未归档、非空、尚未属于任何 Workspace 且 cwd 与某个 Workspace 主目录匹配的会话，重新挂回该 Workspace。\n\n" +
                "会先停止引擎；只修改 workspace.json 中的会话归属与 updatedAt，不改会话日志、标题和归档状态，" +
                "并在同目录写一份 .bak-<时间戳> 备份。完成后按原状态自动重启引擎。\n\n继续吗？"
        )
        .setPositiveButton("继续") { _, _ -> startWorkspaceRepairFlow() }
        .setNegativeButton("取消", null)
        .show()
}

internal fun SettingsActivity.startWorkspaceRepairFlow() {
    if (isDataBusy()) return
    dataOp = OP_REPAIR
    dataOpRestart = engineActive()
    waitingForRestart = false
    beginDataStop("正在停止引擎以检查会话归属…") { runWorkspaceRepairPreview() }
}

private fun SettingsActivity.runWorkspaceRepairPreview() {
    Thread({
        try {
            EngineState.phase = "installing"
            EngineState.status = "正在检查未分组会话…"
            val plan = WorkspaceRepair.plan(UserData.dshDir(this))
            runOnUiThread {
                if (isFinishing || dataOp != OP_REPAIR) {
                    if (isFinishing) finishDataOp("已取消修复")
                    return@runOnUiThread
                }
                showWorkspaceRepairPreview(plan)
            }
        } catch (e: Throwable) {
            finishDataOp("检查未分组会话失败：${e.message ?: e.javaClass.simpleName}", true)
        }
    }, "dsh-workspace-repair-plan").start()
}

internal fun SettingsActivity.showWorkspaceRepairPreview(plan: WorkspaceRepair.Plan) {
    if (dataOp != OP_REPAIR) return
    val message = buildString {
        if (plan.matches.isEmpty()) {
            append("没有需要修复的会话。不会写入任何文件。\n")
        } else {
            append("将把 ").append(plan.matches.size).append(" 个会话挂回：\n")
            for (match in plan.matches) {
                val title = match.workspaceTitle.ifBlank { match.workspaceId }
                append("• ").append(match.sessionId).append(" → ").append(title)
                append("（").append(match.cwd).append("）\n")
            }
        }
        val counts = plan.skipCounts()
        if (counts.isNotEmpty()) {
            append("\n跳过：")
            append(counts.entries.joinToString("，") { "${it.key.label} ${it.value} 个" })
            append("\n")
        }
        if (plan.matches.isNotEmpty()) {
            append("\n会话日志、标题与归档状态不会改变；只写 workspace.json。")
        }
    }
    val text = TextView(this).apply {
        text = message
        textSize = 14f
        setLineSpacing(0f, 1.25f)
        setPadding(0, 0, 0, 0)
    }
    val scroller = ScrollView(this).apply {
        addView(text, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    val restart = dataOpRestart
    val builder = AlertDialog.Builder(this)
        .setTitle(if (plan.matches.isEmpty()) "无需修复" else "修复未分组会话")
        .setView(scroller)
        .setNegativeButton("取消") { _, _ -> finishDataOp("已取消修复") }
        .setOnCancelListener {
            if (dataOp == OP_REPAIR) finishDataOp("已取消修复")
        }
    if (plan.matches.isEmpty()) {
        builder.setPositiveButton("关闭") { _, _ -> finishDataOp("没有需要修复的会话") }
    } else {
        builder.setPositiveButton(if (restart) "应用并重启" else "应用") { _, _ ->
            if (dataOp == OP_REPAIR) applyWorkspaceRepair(plan)
        }
    }
    builder.show()
}

private fun SettingsActivity.applyWorkspaceRepair(plan: WorkspaceRepair.Plan) {
    Thread({
        try {
            EngineState.phase = "installing"
            EngineState.status = "正在写入会话归属…"
            val result = WorkspaceRepair.apply(plan)
            val restart = dataOpRestart
            finishDataOp(
                "已把 ${result.applied.size} 个会话挂回 Workspace，已备份为 ${result.backup.name}" +
                    if (restart) "，正在启动引擎…" else "，点击启动引擎后生效"
            )
        } catch (e: Throwable) {
            finishDataOp("修复未分组会话失败：${e.message ?: e.javaClass.simpleName}", true)
        }
    }, "dsh-workspace-repair-apply").start()
}
