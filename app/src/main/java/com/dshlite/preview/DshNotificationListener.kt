package com.dshlite.preview

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory ring buffer of notifications seen after the user granted
 * notification-listener access. Never persisted to disk.
 */
object NotificationStore {
    private const val MAX_ITEMS = 50

    data class Entry(
        val key: String,
        val packageName: String,
        val appLabel: String,
        val title: String,
        val text: String,
        val time: Long,
    )

    private val entries = LinkedHashMap<String, Entry>()

    @Synchronized
    fun put(entry: Entry) {
        entries.remove(entry.key)
        entries[entry.key] = entry
        while (entries.size > MAX_ITEMS) {
            val first = entries.keys.firstOrNull() ?: break
            entries.remove(first)
        }
    }

    @Synchronized
    fun remove(key: String) {
        entries.remove(key)
    }

    @Synchronized
    fun snapshot(): List<Entry> = entries.values.toList().asReversed()

    @Synchronized
    fun clear() {
        entries.clear()
    }

    fun query(context: Context, args: JSONObject): String {
        val pkg = args.optString("package", "").trim()
        val limit = args.optInt("limit", 20).coerceIn(1, MAX_ITEMS)
        val all = snapshot().filter { pkg.isEmpty() || it.packageName == pkg }
        val shown = all.take(limit)
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        return buildString {
            append("最近收到的通知（仅开启“通知监听”之后收到的新通知，仅保留内存中最近 ")
            append(MAX_ITEMS).append(" 条，重启后清空）：")
            if (pkg.isNotEmpty()) append(" 过滤包名=").append(pkg)
            append('\n')
            if (all.isEmpty()) {
                append("（暂无通知）")
                return@buildString
            }
            if (all.size > shown.size) append("共 ${all.size} 条，显示最新 ${shown.size} 条\n")
            shown.forEach { e ->
                append("- [").append(fmt.format(Date(e.time))).append("] ")
                append(e.appLabel).append("（").append(e.packageName).append("）")
                if (e.title.isNotBlank()) append("：").append(e.title)
                if (e.text.isNotBlank()) append(" — ").append(e.text)
                append('\n')
            }
        }.trimEnd()
    }
}

class DshNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        // Do not capture DSH Lite's own foreground-service / permission alerts.
        if (sbn.packageName == packageName) return
        val notification = sbn.notification
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().take(200)
        val text = (extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString().orEmpty().take(500)
        if (title.isBlank() && text.isBlank()) return
        val label = try {
            val info = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            sbn.packageName
        }
        NotificationStore.put(
            NotificationStore.Entry(
                key = sbn.key,
                packageName = sbn.packageName,
                appLabel = label,
                title = title,
                text = text,
                time = sbn.postTime,
            )
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn != null) NotificationStore.remove(sbn.key)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        // Keep what we already saw in memory; nothing persisted.
    }
}
