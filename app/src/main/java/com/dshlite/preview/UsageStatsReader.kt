package com.dshlite.preview

import android.app.usage.UsageStatsManager
import android.content.Context
import org.json.JSONObject

/** Aggregated foreground usage time. Requires the user-granted usage-access app-op. */
object UsageStatsReader {
    fun query(context: Context, args: JSONObject): String {
        if (!DataPermissions.isGranted(context, DataPermissions.KEY_USAGE)) {
            throw PermissionRequiredException(
                DataPermissions.KEY_USAGE,
                DataPermissions.deniedMessage(context, DataPermissions.KEY_USAGE),
            )
        }
        val hours = args.optInt("hours", 24).coerceIn(1, 168)
        val limit = args.optInt("limit", 15).coerceIn(1, 50)
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: throw ToolFailureException("此设备不支持使用情况统计")
        val end = System.currentTimeMillis()
        val start = end - hours.toLong() * 3600_000L
        val stats = try {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, end)
        } catch (e: SecurityException) {
            throw PermissionRequiredException(
                DataPermissions.KEY_USAGE,
                DataPermissions.deniedMessage(context, DataPermissions.KEY_USAGE),
            )
        }
        if (stats.isNullOrEmpty()) {
            return "未获取到使用统计：可能尚未授权、系统限制，或该时段没有使用记录。请确认已在「DSH Lite → 设置 → 数据权限」开启“使用情况统计”。"
        }
        val byPackage = HashMap<String, Long>()
        for (s in stats) {
            if (s.totalTimeInForeground > 0) {
                byPackage[s.packageName] = (byPackage[s.packageName] ?: 0L) + s.totalTimeInForeground
            }
        }
        if (byPackage.isEmpty()) {
            return "最近 $hours 小时内没有记录到前台使用时长（系统统计为空）。"
        }
        val pm = context.packageManager
        val sorted = byPackage.entries.sortedByDescending { it.value }
        val shown = sorted.take(limit)
        val totalAll = sorted.sumOf { it.value }
        return buildString {
            append("最近 $hours 小时应用前台使用时长（系统统计为近似值；显示前 ${shown.size} / ${sorted.size} 个）：\n")
            shown.forEach { (pkg, ms) ->
                val label = try {
                    val info = pm.getApplicationInfo(pkg, 0)
                    pm.getApplicationLabel(info).toString()
                } catch (_: Exception) {
                    pkg
                }
                append("- $label ($pkg)：${formatDuration(ms)}\n")
            }
            append("以上合计：${formatDuration(shown.sumOf { it.value })}；全部应用合计：${formatDuration(totalAll)}")
        }
    }

    private fun formatDuration(ms: Long): String {
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return when {
            h > 0 -> "$h 小时 $m 分钟"
            m > 0 -> "$m 分钟"
            else -> "$s 秒"
        }
    }
}
