package com.dshlite.preview

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.StatFs
import android.os.SystemClock
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Foreground downloader for the APK update. Downloads into app-private cache,
 * checks size and SHA-256 before publishing the final file, and never starts an
 * installation by itself. Missing notification permission on Android 13+ only
 * hides the progress notification; the download still runs.
 */
class UpdateDownloadService : Service() {
    enum class Phase { IDLE, DOWNLOADING, VERIFYING, COMPLETED, FAILED, CANCELLED }

    data class State(
        val versionCode: Int = 0,
        val versionName: String = "",
        val received: Long = 0,
        val total: Long = 0,
        val phase: Phase = Phase.IDLE,
        val path: String? = null,
        val message: String? = null,
    )

    @Volatile private var cancelRequested = false
    @Volatile private var worker: Thread? = null
    @Volatile private var connection: HttpURLConnection? = null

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
                if (active) return START_NOT_STICKY
                val url = intent.getStringExtra(EXTRA_URL)
                val sha256 = intent.getStringExtra(EXTRA_SHA256)
                val expectedSize = intent.getLongExtra(EXTRA_SIZE, 0)
                val versionCode = intent.getIntExtra(EXTRA_VERSION_CODE, 0)
                val versionName = intent.getStringExtra(EXTRA_VERSION_NAME) ?: ""
                val fileName = intent.getStringExtra(EXTRA_NAME)
                val valid = !url.isNullOrBlank() && !sha256.isNullOrBlank() &&
                    expectedSize > 0 && versionCode > 0 && !fileName.isNullOrBlank()
                if (!valid) {
                    state = State(
                        versionCode = versionCode,
                        versionName = versionName,
                        phase = Phase.FAILED,
                        message = "更新参数无效",
                    )
                    startForeground(NOTIF_ID, buildProgress(versionName, 0, 0, "更新参数无效"))
                    stopForegroundCompat()
                    stopSelf()
                    return START_NOT_STICKY
                }
                active = true
                cancelRequested = false
                state = State(
                    versionCode = versionCode,
                    versionName = versionName,
                    total = expectedSize,
                    phase = Phase.DOWNLOADING,
                )
                startForeground(NOTIF_ID, buildProgress(versionName, 0, expectedSize, "正在准备下载…"))
                worker = Thread({
                    download(url!!, sha256!!, expectedSize, versionCode, versionName, fileName!!)
                }, "dsh-update-download").also { it.start() }
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (active) {
            cancelRequested = true
            runCatching { connection?.disconnect() }
            worker?.interrupt()
        }
        super.onDestroy()
    }

    private fun download(
        url: String,
        expectedSha256: String,
        expectedSize: Long,
        versionCode: Int,
        versionName: String,
        fileName: String,
    ) {
        val dir = File(cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, fileName)
        val part = File(dir, fileName + ".part")
        var input: InputStream? = null
        var output: FileOutputStream? = null
        var conn: HttpURLConnection? = null
        try {
            if (!UpdateConfig.isTrustedAssetUrl(url, UpdateConfig.isDebuggable(applicationContext))) {
                throw IOException("更新包地址不受信任")
            }
            if (target.parentFile?.canonicalFile != dir.canonicalFile) {
                throw IOException("更新包文件名不合法")
            }
            val stat = StatFs(dir.absolutePath)
            val needed = expectedSize * 2 + FREE_SPACE_MARGIN
            if (stat.availableBytes < needed) throw IOException("存储空间不足，无法下载更新")
            part.delete()
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "DSH-Lite/$versionName (Android)")
                setRequestProperty("Accept", "application/octet-stream")
            }
            connection = conn
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            if (!UpdateConfig.isDebuggable(applicationContext) && conn.url.protocol != "https") {
                throw IOException("下载连接不是 HTTPS")
            }
            val total = if (conn.contentLengthLong > 0) conn.contentLengthLong else expectedSize
            val digest = MessageDigest.getInstance("SHA-256")
            var received = 0L
            var lastProgressAt = 0L
            input = BufferedInputStream(conn.inputStream, BUFFER_SIZE)
            output = FileOutputStream(part)
            val buffer = ByteArray(64 * 1024)
            while (true) {
                if (cancelRequested) throw CancelledException()
                val n = input.read(buffer)
                if (n < 0) break
                received += n
                if (received > expectedSize) throw IOException("更新包大小超出预期")
                output.write(buffer, 0, n)
                digest.update(buffer, 0, n)
                val now = SystemClock.elapsedRealtime()
                if (now - lastProgressAt >= PROGRESS_INTERVAL_MS) {
                    lastProgressAt = now
                    state = state.copy(received = received, total = total, phase = Phase.DOWNLOADING)
                    updateProgress(versionName, received, total)
                }
            }
            output.flush()
            output.fd.sync()
            output.close()
            output = null
            input.close()
            input = null
            if (cancelRequested) throw CancelledException()
            state = state.copy(received = received, total = total, phase = Phase.VERIFYING)
            updateProgress(versionName, received, total, verifying = true)
            val actualSha = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (received != expectedSize) throw IOException("更新包大小不一致")
            if (!actualSha.equals(expectedSha256, ignoreCase = true)) {
                throw IOException("更新包校验失败")
            }
            if (target.exists() && !target.delete()) throw IOException("无法替换旧安装包")
            if (!part.renameTo(target)) throw IOException("无法保存更新包")
            dir.listFiles()?.forEach { file ->
                if (file.name != target.name) runCatching { file.delete() }
            }
            UpdatePrefs.setDownloaded(
                applicationContext,
                target.absolutePath,
                versionCode,
                versionName,
                actualSha,
            )
            UpdatePrefs.setPendingInstallArmed(applicationContext, true)
            state = State(
                versionCode = versionCode,
                versionName = versionName,
                received = received,
                total = total,
                phase = Phase.COMPLETED,
                path = target.absolutePath,
            )
            active = false
            notifyDownloaded(versionName, target)
            stopSelf()
        } catch (e: Throwable) {
            runCatching { output?.close() }
            runCatching { input?.close() }
            runCatching { part.delete() }
            if (cancelRequested || e is CancelledException || e is InterruptedException) {
                state = State(
                    versionCode = versionCode,
                    versionName = versionName,
                    total = expectedSize,
                    phase = Phase.CANCELLED,
                )
                stopForegroundCompat()
            } else {
                val message = e.message ?: "下载失败"
                state = State(
                    versionCode = versionCode,
                    versionName = versionName,
                    received = state.received,
                    total = expectedSize,
                    phase = Phase.FAILED,
                    message = message,
                )
                notifyFailed(versionName, message)
            }
            active = false
            stopSelf()
        } finally {
            runCatching { output?.close() }
            runCatching { input?.close() }
            runCatching { conn?.disconnect() }
            connection = null
            worker = null
        }
    }

    private class CancelledException : Exception("cancelled")

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(CHANNEL_ID, "应用更新", NotificationManager.IMPORTANCE_LOW)
            channel.description = "更新检查与安装包下载"
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildProgress(
        versionName: String,
        received: Long,
        total: Long,
        text: String? = null,
        verifying: Boolean = false,
    ): Notification {
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (verifying) "正在校验更新包" else "正在下载更新 $versionName")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
        if (verifying) {
            builder.setProgress(0, 0, true)
            builder.setContentText(text ?: "确认更新包完整性与版本")
        } else if (total <= 0) {
            builder.setProgress(0, 0, true)
            builder.setContentText(text ?: if (received > 0) StorageReport.formatBytes(received) else "正在准备…")
        } else {
            val percent = ((received * 100) / total).toInt().coerceIn(0, 100)
            builder.setProgress(100, percent, false)
            builder.setContentText(
                if (text != null) text
                else "$percent%（${StorageReport.formatBytes(received)} / ${StorageReport.formatBytes(total)}）"
            )
        }
        val cancelIntent = Intent(this, UpdateDownloadService::class.java).setAction(ACTION_CANCEL)
        val cancelPending = PendingIntent.getService(
            this,
            REQUEST_CANCEL,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "取消下载", cancelPending)
        return builder.build()
    }

    private fun updateProgress(versionName: String, received: Long, total: Long, verifying: Boolean = false) {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildProgress(versionName, received, total, verifying = verifying))
        }
    }

    private fun notifyDownloaded(versionName: String, target: File) {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val note = Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("更新已下载：$versionName")
                .setContentText("点击安装，系统会要求确认")
                .setAutoCancel(true)
                .setContentIntent(openAppIntent())
                .build()
            stopForegroundCompat(detach = true)
            nm.notify(NOTIF_ID, note)
        }
    }

    private fun notifyFailed(versionName: String, message: String) {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val note = Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("更新下载失败")
                .setContentText("$versionName：$message")
                .setAutoCancel(true)
                .setContentIntent(openAppIntent())
                .build()
            stopForegroundCompat()
            nm.notify(NOTIF_ID, note)
        }
    }

    private fun stopForegroundCompat(detach: Boolean = false) {
        if (detach) {
            stopForeground(STOP_FOREGROUND_DETACH)
        } else {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            this,
            REQUEST_OPEN,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        private const val ACTION_START = "com.dshlite.preview.action.UPDATE_DOWNLOAD_START"
        private const val ACTION_CANCEL = "com.dshlite.preview.action.UPDATE_DOWNLOAD_CANCEL"
        private const val EXTRA_URL = "url"
        private const val EXTRA_SHA256 = "sha256"
        private const val EXTRA_SIZE = "size"
        private const val EXTRA_VERSION_CODE = "version_code"
        private const val EXTRA_VERSION_NAME = "version_name"
        private const val EXTRA_NAME = "name"
        private const val CHANNEL_ID = "app_update"
        private const val NOTIF_ID = 0x4450
        private const val REQUEST_CANCEL = 0x4451
        private const val REQUEST_OPEN = 0x4452
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 60_000
        private const val BUFFER_SIZE = 256 * 1024
        private const val FREE_SPACE_MARGIN = 32L * 1024 * 1024
        private const val PROGRESS_INTERVAL_MS = 400L

        @Volatile var state: State = State()
        @Volatile var active: Boolean = false

        fun start(context: Context, release: UpdateRelease, asset: UpdateAsset) {
            val intent = Intent(context, UpdateDownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_URL, asset.url)
                putExtra(EXTRA_SHA256, asset.sha256)
                putExtra(EXTRA_SIZE, asset.size)
                putExtra(EXTRA_VERSION_CODE, release.versionCode)
                putExtra(EXTRA_VERSION_NAME, release.versionName)
                putExtra(EXTRA_NAME, asset.name)
            }
            context.startForegroundService(intent)
        }

        fun cancel(context: Context) {
            val intent = Intent(context, UpdateDownloadService::class.java).setAction(ACTION_CANCEL)
            runCatching { context.startService(intent) }
        }
    }
}
