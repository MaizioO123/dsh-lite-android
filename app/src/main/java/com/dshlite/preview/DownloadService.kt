package com.dshlite.preview

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.Toast
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Foreground download service: streams HTTP(S), content URIs or a local temp
 * file (used after a Blob/Data URL was prepared from the WebView) into a
 * user-chosen SAF URI. Shows progress and supports cancelling.
 */
class DownloadService : Service() {
    @Volatile private var cancelRequested = false
    @Volatile private var worker: Thread? = null
    @Volatile private var connection: HttpURLConnection? = null
    @Volatile private var sourceFile: File? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                cancelRequested = true
                runCatching { connection?.disconnect() }
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (active) {
                    intent.getStringExtra(EXTRA_DEST)?.let { dest ->
                        runCatching { FileUris.delete(applicationContext, Uri.parse(dest)) }
                    }
                    return START_NOT_STICKY
                }
                val sourceType = intent.getStringExtra(EXTRA_SOURCE_TYPE) ?: "http"
                val url = intent.getStringExtra(EXTRA_URL)
                val filePath = intent.getStringExtra(EXTRA_FILE_PATH)
                val destString = intent.getStringExtra(EXTRA_DEST)
                val name = intent.getStringExtra(EXTRA_NAME) ?: "download"
                val mime = intent.getStringExtra(EXTRA_MIME)
                val userAgent = intent.getStringExtra(EXTRA_USER_AGENT)
                val cookie = intent.getStringExtra(EXTRA_COOKIE)
                val sourceOk = when (sourceType) {
                    "http", "content" -> !url.isNullOrBlank()
                    "file" -> !filePath.isNullOrBlank()
                    else -> false
                }
                if (destString.isNullOrBlank() || !sourceOk) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                active = true
                cancelRequested = false
                sourceFile = if (sourceType == "file") File(filePath!!) else null
                startForeground(NOTIF_ID, buildProgress(name, 0, 0, true))
                worker = Thread({
                    download(sourceType, url, filePath, destString, name, mime, userAgent, cookie)
                }, "dsh-download").apply { start() }
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cancelRequested = true
        runCatching { connection?.disconnect() }
        worker?.interrupt()
        active = false
        super.onDestroy()
    }

    private class CancelledException : Exception("cancelled")

    private fun download(
        sourceType: String,
        url: String?,
        filePath: String?,
        destString: String,
        name: String,
        mime: String?,
        userAgent: String?,
        cookie: String?,
    ) {
        var input: InputStream? = null
        var total = -1L
        var conn: HttpURLConnection? = null
        try {
            when (sourceType) {
                "http" -> {
                    conn = (URL(url).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 20000
                        readTimeout = 60000
                        instanceFollowRedirects = true
                        requestMethod = "GET"
                        userAgent?.takeIf { it.isNotBlank() }?.let { setRequestProperty("User-Agent", it) }
                        cookie?.takeIf { it.isNotBlank() }?.let { setRequestProperty("Cookie", it) }
                    }
                    connection = conn
                    val code = conn.responseCode
                    if (code !in 200..299) throw IllegalStateException("HTTP $code")
                    total = conn.contentLengthLong
                    input = conn.inputStream
                }
                "file" -> {
                    val f = File(filePath ?: throw IllegalStateException("缺少文件路径"))
                    if (!f.isFile) throw IllegalStateException("临时文件不存在")
                    total = f.length()
                    input = FileInputStream(f)
                }
                "content" -> {
                    val uri = Uri.parse(url ?: throw IllegalStateException("缺少来源 URI"))
                    input = contentResolver.openInputStream(uri) ?: throw IllegalStateException("无法打开来源文件")
                }
                else -> throw IllegalStateException("不支持的下载来源")
            }
            val resolver = applicationContext.contentResolver
            val dest = Uri.parse(destString)
            val rawOut = resolver.openOutputStream(dest, "w") ?: throw IllegalStateException("无法写入目标文件")
            rawOut.use { output ->
                val src = input ?: throw IllegalStateException("无法读取来源")
                src.use { inp ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    var lastUpdate = 0L
                    while (!cancelRequested) {
                        val n = inp.read(buffer)
                        if (n < 0) break
                        if (n == 0) continue
                        output.write(buffer, 0, n)
                        written += n
                        val now = System.currentTimeMillis()
                        if (now - lastUpdate >= 300) {
                            lastUpdate = now
                            updateProgress(name, written, total)
                        }
                    }
                    if (cancelRequested) throw CancelledException()
                }
            }
            if (cancelRequested) throw CancelledException()
            finishSuccess(name)
        } catch (_: CancelledException) {
            deletePartial(destString)
            finishCancelled(name)
        } catch (e: Exception) {
            deletePartial(destString)
            if (cancelRequested) finishCancelled(name)
            else finishFailure(name, e.message ?: "未知错误")
        } finally {
            runCatching { input?.close() }
            runCatching { connection?.disconnect() }
            connection = null
            runCatching { sourceFile?.delete() }
            sourceFile = null
        }
    }

    private fun deletePartial(destString: String) {
        FileUris.delete(applicationContext, Uri.parse(destString))
    }

    private fun finishSuccess(name: String) {
        active = false
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val note = finalNotification(name, "下载完成：$name", "已保存到所选位置", true)
        stopForeground(true)
        nm.notify(NOTIF_ID, note)
        stopSelf()
    }

    private fun finishCancelled(name: String) {
        active = false
        stopForeground(true)
        notifyFallback("已取消下载：$name")
        stopSelf()
    }

    private fun finishFailure(name: String, message: String) {
        active = false
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val note = finalNotification(name, "下载失败：$name", message, false)
        stopForeground(true)
        nm.notify(NOTIF_ID, note)
        notifyFallback("下载失败：$message")
        stopSelf()
    }

    private fun notifyFallback(message: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.areNotificationsEnabled()) return
        runCatching {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(CHANNEL_ID, "文件下载", NotificationManager.IMPORTANCE_LOW)
            channel.description = "WebView 下载进度与结果"
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildProgress(name: String, written: Long, total: Long, indeterminate: Boolean): Notification {
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("正在下载：$name")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
        if (indeterminate || total <= 0) {
            builder.setProgress(0, 0, true)
            builder.setContentText(if (written > 0) formatBytes(written) else "正在准备…")
        } else {
            val percent = ((written * 100) / total).toInt().coerceIn(0, 100)
            builder.setProgress(100, percent, false)
            builder.setContentText("$percent%（${formatBytes(written)} / ${formatBytes(total)}）")
        }
        val cancelIntent = Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL)
        val cancelPending = PendingIntent.getService(
            this, 20, cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "取消", cancelPending)
        return builder.build()
    }

    private fun updateProgress(name: String, written: Long, total: Long) {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildProgress(name, written, total, total <= 0))
        }
    }

    private fun finalNotification(name: String, title: String, text: String, success: Boolean): Notification {
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            this, 21, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
        else -> String.format(Locale.US, "%.2f GB", bytes / 1024.0 / 1024.0 / 1024.0)
    }

    companion object {
        const val ACTION_START = "com.dshlite.preview.action.DOWNLOAD_START"
        const val ACTION_CANCEL = "com.dshlite.preview.action.DOWNLOAD_CANCEL"
        const val EXTRA_SOURCE_TYPE = "source_type"
        const val EXTRA_URL = "url"
        const val EXTRA_FILE_PATH = "file_path"
        const val EXTRA_DEST = "dest"
        const val EXTRA_NAME = "name"
        const val EXTRA_MIME = "mime"
        const val EXTRA_USER_AGENT = "user_agent"
        const val EXTRA_COOKIE = "cookie"
        private const val CHANNEL_ID = "dsh_downloads"
        private const val NOTIF_ID = 4000
        @Volatile var active: Boolean = false
            private set

        fun isActive(): Boolean = active
    }
}
