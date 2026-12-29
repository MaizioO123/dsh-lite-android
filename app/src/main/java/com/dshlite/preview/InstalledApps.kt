package com.dshlite.preview

import android.content.Context
import android.content.pm.ApplicationInfo
import org.json.JSONObject
import java.util.Locale

/** Lists installed apps. Works without QUERY_ALL_PACKAGES because targetSdk is 28. */
object InstalledApps {
    private data class AppEntry(
        val label: String,
        val packageName: String,
        val version: String,
        val system: Boolean,
    )

    fun query(context: Context, args: JSONObject): String {
        val keyword = args.optString("query", "").trim().lowercase(Locale.ROOT)
        val includeSystem = args.optBoolean("include_system", false)
        val limit = args.optInt("limit", 50).coerceIn(1, 200)
        val pm = context.packageManager
        val packages = runCatching { pm.getInstalledPackages(0) }.getOrElse {
            throw ToolFailureException("无法读取已安装应用列表：${it.message ?: "未知错误"}")
        }
        var totalUser = 0
        var totalSystem = 0
        val matched = ArrayList<AppEntry>()
        for (pi in packages) {
            val app = pi.applicationInfo ?: continue
            val isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (isSystem) totalSystem++ else totalUser++
            if (isSystem && !includeSystem) continue
            val label = runCatching { pm.getApplicationLabel(app).toString() }
                .getOrDefault(pi.packageName)
            if (keyword.isNotEmpty() &&
                !label.lowercase(Locale.ROOT).contains(keyword) &&
                !pi.packageName.lowercase(Locale.ROOT).contains(keyword)
            ) continue
            matched += AppEntry(label, pi.packageName, pi.versionName ?: "?", isSystem)
        }
        matched.sortWith(
            compareBy<AppEntry> { it.label.lowercase(Locale.ROOT) }.thenBy { it.packageName }
        )
        val shown = matched.take(limit)
        return buildString {
            append("已安装应用：共 ${packages.size} 个（用户应用 $totalUser，系统应用 $totalSystem）\n")
            append("当前列出：")
            append(if (includeSystem) "用户 + 系统应用" else "仅用户应用（可传 include_system=true 包含系统应用）")
            append("，匹配 ${matched.size} 个，显示前 ${shown.size} 个")
            if (keyword.isNotEmpty()) append("，关键词：$keyword")
            append('\n')
            if (shown.isEmpty()) append("（没有匹配的应用）\n")
            shown.forEach {
                append("- ${it.label} | ${it.packageName} | 版本 ${it.version} | ")
                append(if (it.system) "系统应用" else "用户应用")
                append('\n')
            }
            if (matched.size > shown.size) {
                append("（其余 ${matched.size - shown.size} 个未显示：可缩小 query 或提高 limit，最大 200）")
            }
        }.trimEnd()
    }
}
