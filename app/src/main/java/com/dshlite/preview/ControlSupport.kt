package com.dshlite.preview

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** In-memory master switch, rate limit and emergency-stop notification for phone control. */
object ControlGuard {
    private const val CHANNEL_ID = "dsh_control"
    private const val NOTIF_ID = 5000

    // Deliberately in-memory: process restart resets phone control to off.
    @Volatile private var enabled = false
    @Volatile private var initialized = false
    private val actionTimes = ArrayDeque<Long>()

    fun isEnabled(): Boolean = enabled

    /** Call once per process: resets the master switch and clears a stale notification. */
    fun ensureInitialized(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
            enabled = false
            updateNotification(context)
        }
    }

    fun setEnabled(context: Context, value: Boolean) {
        val previous = enabled
        enabled = value
        if (!value) ControlConfirmations.cancelAll()
        updateNotification(context)
        if (previous != value) {
            ControlAudit.log(context, "system", "手机操控总开关", if (value) "开启" else "关闭")
        }
    }

    fun emergencyStop(context: Context) {
        if (!enabled) {
            ControlConfirmations.cancelAll()
            return
        }
        enabled = false
        ControlConfirmations.cancelAll()
        updateNotification(context)
        ControlAudit.log(context, "system", "紧急停止", "已关闭手机操控总开关")
        runCatching {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(context.applicationContext, "已紧急停止手机操控", Toast.LENGTH_LONG).show()
            }
        }
    }

    @Synchronized
    fun checkRateLimit(): Boolean {
        val now = System.currentTimeMillis()
        while (actionTimes.isNotEmpty() && now - actionTimes.first() > 10_000) actionTimes.removeFirst()
        if (actionTimes.size >= 12) return false
        actionTimes.addLast(now)
        return true
    }

    private fun updateNotification(context: Context) {
        val app = context.applicationContext
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(CHANNEL_ID, "手机操控", NotificationManager.IMPORTANCE_LOW).apply {
            description = "手机操控开启时的常驻提示与紧急停止入口"
        }
        nm.createNotificationChannel(channel)
        if (!enabled) {
            nm.cancel(NOTIF_ID)
            return
        }
        val open = PendingIntent.getActivity(
            app, 30, Intent(app, SettingsActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getBroadcast(
            app, 31,
            Intent(app, ControlStopReceiver::class.java).setAction(ControlStopReceiver.ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("手机操控已启用")
            .setContentText("每次点击/输入/截图都会弹窗确认，敏感界面会被拦截")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "紧急停止", stop)
            .build()
        nm.notify(NOTIF_ID, notification)
    }
}

class ControlStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == ACTION_STOP) ControlGuard.emergencyStop(context)
    }

    companion object {
        const val ACTION_STOP = "com.dshlite.preview.action.CONTROL_STOP"
    }
}

object ControlAudit {
    private val lock = Any()

    fun log(context: Context, tool: String, summary: String, outcome: String) {
        synchronized(lock) {
            runCatching {
                val dir = File(context.filesDir, "logs").apply { mkdirs() }
                val file = File(dir, "control.log")
                if (file.length() > 2L * 1024 * 1024) {
                    file.writeText(file.readText().takeLast(1024 * 1024))
                }
                val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
                file.appendText("[${fmt.format(Date())}] $tool | $summary | $outcome\n")
            }
        }
    }
}

/** Native confirmation requests; one at a time, 60 s timeout, cancelled on emergency stop. */
object ControlConfirmations {
    private val gate = Any()
    private val pendingLock = Any()
    private val pending = HashMap<Long, Pending>()
    private var nextId = 1L
    private class Pending(val latch: CountDownLatch) {
        @Volatile var approved = false
    }

    fun request(context: Context, title: String, message: String, timeoutMs: Long = 60_000): Boolean {
        synchronized(gate) {
            if (!ControlGuard.isEnabled()) return false
            val id: Long
            val p: Pending
            synchronized(pendingLock) {
                id = nextId++
                p = Pending(CountDownLatch(1))
                pending[id] = p
            }
            val shown = ControlConfirmOverlay.show(context.applicationContext, id, title, message) { allow ->
                respond(id, allow)
            }
            if (!shown) {
                synchronized(pendingLock) { pending.remove(id) }
                ControlAudit.log(context, "confirm", "显示确认弹窗", "失败（需要悬浮确认窗权限）")
                return false
            }
            ControlAudit.log(context, "confirm", "显示确认弹窗：$title", "等待用户")
            val finished = try {
                p.latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                false
            }
            synchronized(pendingLock) { pending.remove(id) }
            if (!finished) {
                ControlConfirmOverlay.dismiss(id)
                ControlAudit.log(context, "confirm", "等待用户确认", "超时自动拒绝")
                return false
            }
            val approved = p.approved && ControlGuard.isEnabled()
            ControlAudit.log(context, "confirm", "用户确认", if (approved) "允许本次" else "拒绝")
            return approved
        }
    }

    fun respond(id: Long, allow: Boolean) {
        val p = synchronized(pendingLock) { pending[id] } ?: return
        p.approved = allow
        p.latch.countDown()
    }

    fun cancelAll() {
        val list = synchronized(pendingLock) {
            val v = pending.values.toList()
            pending.clear()
            v
        }
        list.forEach {
            it.approved = false
            it.latch.countDown()
        }
        ControlConfirmOverlay.dismissAll()
    }
}

/** Detects password fields, sensitive packages and payment/OTP keywords. */
object SensitiveScreens {
    private val BLOCKED_PACKAGES = setOf(
        "com.android.settings",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.systemui",
        "com.eg.android.AlipayGphone",
        "com.unionpay",
        "com.icbc",
        "com.chinamworld.main",
        "com.chinamworld.bocmbci",
        "com.android.bankabc",
        "com.cmbchina.ccd.pluto.cmbActivity",
        "com.bankcomm.Bankcomm",
        "com.yitong.mbank.psbc",
        "com.ecitic.bank.mobile",
        "com.cgbchina.xpt",
        "com.spdbccc.app",
        "com.google.android.apps.authenticator2",
    )
    private val KEYWORDS = listOf(
        "支付密码", "收付款", "确认支付", "付款", "转账", "银行卡", "验证码", "输入密码",
        "支付", "钱包", "提现", "免密支付", "自动扣款",
    )

    data class Risk(val blocked: Boolean, val reason: String)

    fun assess(context: Context, root: AccessibilityNodeInfo?): Risk {
        if (root == null) return Risk(false, "")
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg == context.packageName) return Risk(false, "")
        if (BLOCKED_PACKAGES.any { pkg == it || pkg.startsWith("$it.") }) {
            return Risk(true, "应用 $pkg 属于受保护的敏感应用")
        }
        val texts = StringBuilder()
        var password = false
        var visited = 0
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty() && visited < 1500) {
            val n = queue.removeFirst()
            visited++
            if (n.isPassword) password = true
            if (n.isVisibleToUser) {
                n.text?.toString()?.let { if (texts.length < 4000) texts.append(it).append(' ') }
                n.contentDescription?.toString()?.let { if (texts.length < 4000) texts.append(it).append(' ') }
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.add(it) }
            }
        }
        if (password) return Risk(true, "当前界面包含密码输入框")
        val kw = KEYWORDS.firstOrNull { texts.contains(it) }
        if (kw != null) return Risk(true, "当前界面包含敏感关键词“$kw”")
        return Risk(false, "")
    }
}
