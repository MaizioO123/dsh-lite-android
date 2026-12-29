package com.dshlite.preview

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import java.util.concurrent.atomic.AtomicBoolean
import rikka.shizuku.Shizuku

/**
 * One-tap way to obtain WRITE_SECURE_SETTINGS through Shizuku (the same path
 * DSH Go offers for its A11yKeeper). The binding runs our
 * [SecureSettingsGrantService] as shell/root and executes `pm grant` for this
 * app only. When Shizuku is unavailable the UI shows the equivalent ADB command.
 */
object ShizukuGrant {
    private const val REQUEST_CODE = 0x5A17
    private val main = Handler(Looper.getMainLooper())

    private var pending: ((Boolean) -> Unit)? = null
    private var listenerRegistered = false
    private val listener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode != REQUEST_CODE) return@OnRequestPermissionResultListener
        val cb = pending
        pending = null
        main.post { cb?.invoke(grantResult == PackageManager.PERMISSION_GRANTED) }
    }

    fun isRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun hasPermission(): Boolean = runCatching {
        isRunning() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun grant(context: Context, onDone: (Boolean, String) -> Unit) {
        val app = context.applicationContext
        val finish: (Boolean, String) -> Unit = { ok, message -> main.post { onDone(ok, message) } }
        if (!isRunning()) {
            finish(false, "未检测到 Shizuku 服务；请先启动 Shizuku，或使用 ADB 命令")
            return
        }
        if (hasPermission()) {
            bindAndGrant(app, finish)
            return
        }
        if (pending != null) {
            finish(false, "正在等待 Shizuku 授权")
            return
        }
        pending = { granted ->
            if (granted) bindAndGrant(app, finish) else finish(false, "未在 Shizuku 中允许授权")
        }
        runCatching {
            if (!listenerRegistered) {
                Shizuku.addRequestPermissionResultListener(listener)
                listenerRegistered = true
            }
            Shizuku.requestPermission(REQUEST_CODE)
        }.onFailure {
            pending = null
            finish(false, "无法请求 Shizuku 权限: ${it.message}")
        }
    }

    private fun bindAndGrant(context: Context, finish: (Boolean, String) -> Unit) {
        val versionCode = runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= 28) {
                info.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                info.versionCode
            }
        }.getOrDefault(1)
        val args = Shizuku.UserServiceArgs(ComponentName(context, SecureSettingsGrantService::class.java))
            .daemon(false)
            .processNameSuffix("grant")
            .debuggable((context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0)
            .version(versionCode)
        val done = AtomicBoolean(false)
        lateinit var conn: ServiceConnection
        conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                Thread({
                    val ok = runCatching {
                        val svc = ISecureSettingsGrant.Stub.asInterface(service)
                        svc.grantWriteSecureSettings(Process.myUid() / 100000, context.packageName)
                    }.isSuccess && AccessibilityKeeper.granted(context)
                    main.post { runCatching { Shizuku.unbindUserService(args, conn, true) } }
                    if (done.compareAndSet(false, true)) {
                        finish(
                            ok,
                            if (ok) "已通过 Shizuku 授予自动恢复权限"
                            else "授权失败：请确认 Shizuku 以 shell/root 权限运行，或改用 ADB 命令",
                        )
                    }
                }, "shizuku-grant").apply { isDaemon = true }.start()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (done.compareAndSet(false, true)) finish(false, "Shizuku 服务已断开")
            }
        }
        runCatching { Shizuku.bindUserService(args, conn) }.onFailure {
            if (done.compareAndSet(false, true)) finish(false, "无法连接 Shizuku 权限服务: ${it.message}")
        }
    }
}
