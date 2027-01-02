package com.dshlite.preview

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class DshService : Service() {
    private var process: Process? = null
    private var mcpServer: DeviceInfoMcpServer? = null
    @Volatile private var stopping = false
    @Volatile private var lastUrl: String? = null
    @Volatile private var autoRestartUsed = false
    @Volatile private var engineGeneration = 0
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var keeperRunning = true
    private var keeperThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ControlGuard.ensureInitialized(this)
        createChannel()
        keeperRunning = true
        keeperThread = Thread {
            while (keeperRunning) {
                runCatching { AccessibilityKeeper.check(this) }
                try {
                    Thread.sleep(5_000)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }.apply {
            isDaemon = true
            name = "dsh-a11y-keeper-loop"
            start()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            // Never auto-start the engine from a system-created null intent.
            stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            stopping = true
            thread(name = "dsh-stop") {
                stopEngine()
                releaseWakeLock()
                EngineState.phase = "stopped"
                EngineState.status = "已停止"
                EngineState.url = null
                stopForeground(true)
                stopSelf()
            }
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_SYNC_WAKE) {
            syncWakeLock()
            return START_NOT_STICKY
        }

        val live = process
        if (live != null && live.isAlive) {
            EngineState.phase = "running"
            EngineState.status = "DSH 运行中"
            EngineState.error = null
            lastUrl?.let { EngineState.url = it }
            syncWakeLock()
            updateNotification("DSH 运行中 · 点击打开界面")
            return START_NOT_STICKY
        }

        stopping = false
        autoRestartUsed = false
        engineGeneration++
        EngineState.resetForStart()
        startForeground(NOTIF_ID, buildNotification("正在启动 DSH 引擎…"))
        thread(name = "dsh-engine") { runEngine() }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app from recents must stop the engine and clear its
        // foreground notification; a background service must not keep the
        // engine alive after the user explicitly dismissed the app.
        stopping = true
        thread(name = "dsh-task-removed") {
            runCatching { stopEngine() }
            releaseWakeLock()
            EngineState.phase = "stopped"
            EngineState.status = "已停止"
            EngineState.url = null
            runCatching { stopForeground(true) }
            runCatching {
                (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_ID)
            }
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        stopping = true
        keeperRunning = false
        keeperThread?.interrupt()
        keeperThread = null
        val p = process
        if (p != null && p.isAlive) {
            stopEngine()
        }
        super.onDestroy()
    }

    private fun runEngine() {
        val logFile = logFile()
        val generation = engineGeneration
        acquireWakeLockIfEnabled()
        try {
            val rootfs = RuntimeInstaller.rootfsDir(this)
            if (!RuntimeInstaller.isReady(this)) throw IllegalStateException("运行时尚未准备完成")
            appendLog(logFile, "==== launch ====")
            UserData.ensureMigrated(this)
            val l2s = L2sStore.prepare(this)
            if (l2s.migrated) {
                appendLog(
                    logFile,
                    "l2s materialized for PRoot: links=${l2s.materializedLinks} " +
                        "storesRemoved=${l2s.removedStores} skipped=${l2s.skippedLinks} " +
                        "remaining=${l2s.remainingLiveLinks}",
                )
            }
            val dshData = UserData.dshDir(this)
            val workspaceData = UserData.workspaceDir(this)
            appendLog(logFile, "userdata: ${UserData.rootDir(this).absolutePath}")
            val sandbox = SandboxSupport.probe(this)
            val sandboxOn = sandbox.available
            val permissionMode = if (sandboxOn) {
                SandboxSupport.SANDBOX_MODE
            } else {
                SandboxSupport.FALLBACK_MODE
            }
            appendLog(
                logFile,
                "sandbox: landlock=${if (sandboxOn) "available" else "unavailable"} " +
                    "(${sandbox.detail}); permissionMode=$permissionMode"
            )
            if (sandboxOn) {
                File(rootfs, SandboxSupport.GUEST_NATIVE_DIR.removePrefix("/")).mkdirs()
                writeSandboxRunner(rootfs)
            }
            writeResolvConf(rootfs)
            val mcp = DeviceInfoMcpServer(this) { message -> appendLog(logFile, "mcp: $message") }.start()
            mcpServer = mcp
            writeWebPatch(rootfs, mcp.port, mcp.token, sandboxOn)
            appendLog(logFile, "device MCP started on 127.0.0.1:${mcp.port}")
            val port = pickPort()
            EngineState.port = port
            val nativeDir = applicationInfo.nativeLibraryDir
            val tmp = File(cacheDir, "proot-tmp").apply { mkdirs() }
            val prootPidFile = File(cacheDir, "proot.pid").apply { delete() }
            val wrapper = File(cacheDir, "launch-proot.sh").apply {
                writeText("#!/system/bin/sh\necho \$\$ > \"\$DSH_PROOT_PID_FILE\"\nexec \"\$@\"\n")
                setExecutable(true)
            }
            val guestEnv = listOf(
                "HOME=/root",
                "USER=root",
                "LOGNAME=root",
                "SHELL=/bin/bash",
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                "LANG=C.UTF-8",
                "TERM=xterm-256color",
                "TMPDIR=/tmp",
                "DSH_HOME=/root/.dsh",
                "XDG_DATA_DIRS=/usr/local/share:/usr/share:/system",
                "NODE_OPTIONS=--dns-result-order=ipv4first --import=/opt/dsh-lite/direct/proot-dns.mjs",
                "DSH_PERMISSION_MODE=$permissionMode",
            )
            val argv = ArrayList<String>()
            argv += "/system/bin/sh"
            argv += wrapper.absolutePath
            argv += "$nativeDir/libproot.so"
            if (sandboxOn) {
                // PRoot execs the guest through this loader (nativeLibraryDir);
                // expose it to the guest so the sandbox runner can grant it to Landlock.
                argv += listOf("-b", "$nativeDir:${SandboxSupport.GUEST_NATIVE_DIR}")
            }
            argv += listOf(
                "--kill-on-exit", "--link2symlink", "--sysvipc", "-L", "-0",
                "--rootfs=$rootfs", "--cwd=/root",
                "-b", "/dev",
                "-b", "/dev/urandom:/dev/random",
                "-b", "/proc",
                "-b", "/proc/self/fd:/dev/fd",
                "-b", "/proc/self/fd/0:/dev/stdin",
                "-b", "/proc/self/fd/1:/dev/stdout",
                "-b", "/proc/self/fd/2:/dev/stderr",
                "-b", "/sys",
                "-b", "${rootfs.absolutePath}/var/lib/dsh-lite/empty:/sys/fs/selinux",
                "-b", "${rootfs.absolutePath}/var/lib/dsh-lite/shm:/dev/shm",
                "-b", "/system",
                "-b", "/apex",
                "-b", "${dshData.absolutePath}:/root/.dsh",
                "-b", "${workspaceData.absolutePath}:/root/workspace",
                "/usr/bin/env", "-i",
            )
            argv.addAll(guestEnv)
            argv += "/bin/sh"
            argv += "-c"
            argv += "echo \$\$ > /tmp/dsh-web.pid; exec /usr/local/bin/dsh web --patch /etc/dsh-lite/web.patch.yml --host 127.0.0.1 --port $port --no-open"

            val pb = ProcessBuilder(argv).directory(filesDir)
            val env = pb.environment()
            env.clear()
            env["PATH"] = "/system/bin:/system/xbin"
            env["HOME"] = filesDir.absolutePath
            env["TMPDIR"] = tmp.absolutePath
            env["ANDROID_ROOT"] = System.getenv("ANDROID_ROOT") ?: "/system"
            env["ANDROID_DATA"] = System.getenv("ANDROID_DATA") ?: "/data"
            env["PROOT_LOADER"] = "$nativeDir/libproot-loader.so"
            env["PROOT_TMP_DIR"] = tmp.absolutePath
            // Deliberately leave PROOT_L2S_DIR unset. PRoot's faked hard links
            // in the bind-mounted user data are readable only when their l2s
            // backing files live in the same directory (and therefore in the
            // same bind mount). The default co-located layout stays inside
            // files/userdata and survives runtime rootfs replacement. Setting
            // PROOT_L2S_DIR to a shared store outside the rootfs makes lstat()
            // look successful while open() fails with ENOENT, hiding sessions.
            env["LD_LIBRARY_PATH"] = nativeDir
            env["DSH_PROOT_PID_FILE"] = prootPidFile.absolutePath
            appendLog(logFile, "launching port=$port abi=${RuntimeInstaller.detectAbi()}")

            val p = pb.start()
            process = p
            val ready = AtomicBoolean(false)
            val tokenRegex = Regex("""dsh web: (http://127\.0\.0\.1:(\d+)/)\?token=([A-Za-z0-9_-]+)""")

            val outThread = thread(name = "dsh-stdout") {
                try {
                    p.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            appendLog(logFile, "out: ${redact(line)}")
                            if (!ready.get()) {
                                val match = tokenRegex.find(line)
                                if (match != null) {
                                    ready.set(true)
                                    val base = match.groupValues[1]
                                    val parsedPort = match.groupValues[2].toIntOrNull() ?: port
                                    val token = match.groupValues[3]
                                    thread(name = "dsh-ready") { waitForPort(parsedPort, base, token, logFile, generation) }
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
            val errThread = thread(name = "dsh-stderr") {
                try {
                    p.errorStream.bufferedReader().useLines { lines ->
                        lines.forEach { appendLog(logFile, "err: ${redact(it)}") }
                    }
                } catch (_: Exception) {
                }
            }

            val tokenDeadline = System.currentTimeMillis() + TOKEN_TIMEOUT_MS
            while (p.isAlive && !ready.get() && System.currentTimeMillis() < tokenDeadline && !stopping) {
                Thread.sleep(500)
            }
            if (!stopping && !ready.get() && p.isAlive) {
                EngineState.error = "启动超时：5 分钟内未拿到带令牌的入口地址"
                EngineState.phase = "error"
                appendLog(logFile, "startup timeout, killing")
                killProcessTree(p)
            }
            val exit = p.waitFor()
            outThread.join(1500)
            errThread.join(1500)
            if (!stopping) {
                appendLog(logFile, "engine exited code=$exit")
                if (!tryAutoRestart("exit=$exit")) {
                    EngineState.phase = "error"
                    EngineState.error = if (autoRestartUsed) {
                        "DSH 引擎异常退出，自动重启后仍失败 (exit=$exit)"
                    } else {
                        "DSH 引擎已退出 (exit=$exit)"
                    }
                }
            }
        } catch (e: Exception) {
            appendLog(logFile, "launch failed: ${e.stackTraceToString()}")
            if (!stopping && !tryAutoRestart("launch failed: ${e.message}")) {
                EngineState.phase = "error"
                EngineState.error = "启动失败: ${e.message}"
            } else if (stopping) {
                EngineState.phase = "error"
                EngineState.error = "启动失败: ${e.message}"
            }
        } finally {
            mcpServer?.stop()
            mcpServer = null
            releaseWakeLock()
        }
    }

    private fun waitForPort(port: Int, base: String, token: String, logFile: File, generation: Int) {
        val deadline = System.currentTimeMillis() + PORT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline && !stopping &&
            generation == engineGeneration && process?.isAlive == true
        ) {
            if (canConnect(port)) {
                lastUrl = "$base?token=$token"
                EngineState.url = lastUrl
                EngineState.phase = "running"
                EngineState.status = "DSH 运行中"
                EngineState.error = null
                updateNotification("DSH 运行中 · 点击打开界面")
                appendLog(logFile, "ready on 127.0.0.1:$port")
                return
            }
            Thread.sleep(250)
        }
        if (!stopping && generation == engineGeneration) {
            EngineState.phase = "error"
            EngineState.error = "端口 $port 未在限定时间内就绪"
            appendLog(logFile, "port readiness timeout")
            process?.let { killProcessTree(it) }
        }
    }

    private fun tryAutoRestart(reason: String): Boolean {
        if (stopping || autoRestartUsed) return false
        autoRestartUsed = true
        val logFile = logFile()
        appendLog(logFile, "engine abnormal exit ($reason); auto-restart in 3s")
        EngineState.phase = "starting"
        EngineState.status = "引擎异常退出，3 秒后自动重启…"
        EngineState.error = null
        EngineState.url = null
        lastUrl = null
        updateNotification("引擎异常退出，3 秒后自动重启…")
        val generation = engineGeneration
        thread(name = "dsh-auto-restart") {
            var waited = 0
            while (waited < 3000 && !stopping && generation == engineGeneration) {
                Thread.sleep(200)
                waited += 200
            }
            if (!stopping && generation == engineGeneration) {
                appendLog(logFile, "auto-restarting engine")
                runEngine()
            }
        }
        return true
    }

    internal fun keepAwakeEnabled(): Boolean =
        getSharedPreferences(DataPermissions.PREFS, MODE_PRIVATE)
            .getBoolean(PREF_KEEP_AWAKE, true)

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLockIfEnabled() {
        if (!keepAwakeEnabled()) return
        val existing = wakeLock
        if (existing != null && existing.isHeld) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DSH Lite:engine")
        lock.setReferenceCounted(false)
        runCatching { lock.acquire() }
        wakeLock = lock
    }

    private fun releaseWakeLock() {
        val lock = wakeLock
        wakeLock = null
        runCatching { if (lock != null && lock.isHeld) lock.release() }
    }

    private fun syncWakeLock() {
        val live = process?.isAlive == true && !stopping
        if (keepAwakeEnabled() && live) acquireWakeLockIfEnabled() else releaseWakeLock()
    }

    private fun killProcessTree(p: Process) {
        val rootfs = RuntimeInstaller.rootfsDir(this)
        val pidFile = File(rootfs, "tmp/dsh-web.pid")
        val nodePid = runCatching { pidFile.readText().trim().toIntOrNull() }.getOrNull()
        if (nodePid != null) runCatching { Os.kill(nodePid, OsConstants.SIGTERM) }
        var waited = 0
        while (p.isAlive && waited < 5000) {
            Thread.sleep(100)
            waited += 100
        }
        if (p.isAlive) {
            val prootPid = runCatching { File(cacheDir, "proot.pid").readText().trim().toIntOrNull() }.getOrNull()
            if (prootPid != null) runCatching { Os.kill(prootPid, OsConstants.SIGQUIT) }
            waited = 0
            while (p.isAlive && waited < 2000) {
                Thread.sleep(100)
                waited += 100
            }
        }
        if (p.isAlive) runCatching { p.destroyForcibly() }
        runCatching { pidFile.delete() }
    }

    private fun stopEngine() {
        stopping = true
        val p = process
        if (p != null && p.isAlive) killProcessTree(p)
        process = null
        mcpServer?.stop()
        mcpServer = null
        lastUrl = null
        EngineState.url = null
        releaseWakeLock()
    }

    private fun writeWebPatch(rootfs: File, port: Int, token: String, sandboxOn: Boolean) {
        val yaml = buildString {
            appendLine("- insert:")
            appendLine("    - id: mcp-device")
            appendLine("      name: '@deepseek-ai/dsh-mcp-client'")
            appendLine("      config:")
            appendLine("        serverName: device")
            appendLine("        transport: streamable-http")
            appendLine("        url: http://127.0.0.1:$port/mcp")
            appendLine("        headers:")
            appendLine("          Authorization: Bearer $token")
            appendLine("        failOnStartupError: false")
            appendLine("        # Control tools may wait up to 60 s for native confirmation.")
            appendLine("        toolCallTimeoutMs: 90000")
            appendLine("# Tool approvals stay enabled in both sandboxed and fallback modes.")
            appendLine("- id: approval")
            appendLine("  config:")
            appendLine("    policy: ask")
            appendLine("# The app's bound workspace is the fallback cwd and policy root.")
            appendLine("- id: sandbox-policy")
            appendLine("  config:")
            appendLine("    mode: !!js process.env.DSH_PERMISSION_MODE ?? 'workspace-write'")
            appendLine("    workspaceRoot: /root/workspace")
            appendLine("- id: working-directory")
            appendLine("  config:")
            appendLine("    defaultDirectory: /root/workspace")
            if (sandboxOn) {
                appendLine("# Landlock grants are built by our runner: the stock profile's")
                appendLine("# read-only root does not cover PRoot bind mounts or its loader.")
                appendLine("- id: sandbox")
                appendLine("  name: '@deepseek-ai/dsh-sandbox-local'")
                appendLine("  config:")
                appendLine("    runnerCommand:")
                appendLine("      - ${SandboxSupport.RUNNER_GUEST_PATH}")
                appendLine("    runnerFailureSignatures:")
                appendLine("      - 'dsh-lite-sandbox:'")
                appendLine("      - 'landlock-run:'")
            }
            appendLine("- id: permission")
            appendLine("  config:")
            appendLine("    presets:")
            if (sandboxOn) {
                appendLine("      read-only:")
                appendLine("        sandbox: read-only")
                appendLine("        approval: ask")
                appendLine("      workspace-write:")
                appendLine("        sandbox: workspace-write")
                appendLine("        approval: ask")
            }
            // Without Landlock the session picker only offers full access; the
            // ask policy still keeps tool approval prompts enabled.
            appendLine("      danger-full-access:")
            appendLine("        sandbox: danger-full-access")
            appendLine("        approval: ask")
        }
        File(rootfs, "etc/dsh-lite/web.patch.yml").writeText(yaml)
    }

    /**
     * Generates the runner DSH invokes with its bubblewrap-compatible profile.
     * It converts that profile to the bundled landlock-run CLI and adds grants
     * the stock profile lacks under PRoot: the app's nativeLibraryDir (the real
     * execve target is PROOT_LOADER there), host bind mounts and device nodes.
     * Unknown profile arguments fail closed.
     */
    private fun writeSandboxRunner(rootfs: File) {
        val abi = RuntimeInstaller.detectAbi()
        val pkg = if (abi == "arm64-v8a") {
            "node-addon-system-linux-arm64"
        } else {
            "node-addon-system-linux-x64"
        }
        val landlock = "/opt/dsh/node_modules/@deepseek-ai/$pkg/bin/landlock-run"
        val d = "$"
        val script = """
            #!/bin/bash
            # Generated by DSH Lite at engine start. Do not edit in place.
            LANDLOCK="$landlock"
            ro=(/ /dev /proc /sys /root/workspace ${SandboxSupport.GUEST_NATIVE_DIR})
            rw=(/dev/null)
            [ -e /dev/ptmx ] && rw+=(/dev/ptmx)
            [ -e /dev/pts ] && rw+=(/dev/pts)
            [ -d /system ] && ro+=(/system)
            [ -d /apex ] && ro+=(/apex)
            while [ "${d}#" -gt 0 ]; do
              case "${d}1" in
                --ro-bind) shift 3 ;;
                --dev) shift 2 ;;
                --unshare-pid|--die-with-parent) shift ;;
                --proc) shift 2 ;;
                --tmpfs)
                  shift
                  if [ "${d}#" -gt 0 ] && [ "${d}1" = "/tmp" ]; then rw+=(/tmp); fi
                  shift
                  ;;
                --bind)
                  shift
                  shift
                  if [ "${d}#" -gt 0 ]; then rw+=("${d}1"); shift; fi
                  ;;
                --) shift; break ;;
                *)
                  echo "dsh-lite-sandbox: unsupported profile argument: ${d}1" >&2
                  exit 125
                  ;;
              esac
            done
            if [ "${d}#" -eq 0 ]; then
              echo "dsh-lite-sandbox: missing command" >&2
              exit 125
            fi
            args=()
            for p in "${d}{rw[@]}"; do args+=(--rw "${d}p"); done
            for p in "${d}{ro[@]}"; do
              skip=0
              for q in "${d}{rw[@]}"; do
                if [ "${d}p" = "${d}q" ]; then skip=1; fi
              done
              if [ "${d}skip" -eq 0 ]; then args+=(--ro "${d}p"); fi
            done
            exec "${d}LANDLOCK" "${d}{args[@]}" -- "${d}@"
        """.trimIndent() + "\n"
        val runner = File(rootfs, SandboxSupport.RUNNER_GUEST_PATH.removePrefix("/"))
        runner.parentFile?.mkdirs()
        runner.writeText(script)
        runner.setExecutable(true, false)
    }

    private fun pickPort(): Int {
        for (candidate in 3080..3110) {
            try {
                ServerSocket(candidate, 1, InetAddress.getByName("127.0.0.1")).use { return candidate }
            } catch (_: Exception) {
            }
        }
        return ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
    }

    private fun canConnect(port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 400); true }
    } catch (_: Exception) {
        false
    }

    private fun writeResolvConf(rootfs: File) {
        try {
            val cm = getSystemService(ConnectivityManager::class.java) ?: return
            val network = cm.activeNetwork ?: return
            val dns = cm.getLinkProperties(network)?.dnsServers?.mapNotNull { it.hostAddress }?.distinct() ?: return
            if (dns.isEmpty()) return
            val text = dns.take(3).joinToString("\n") { "nameserver $it" } +
                "\noptions timeout:2 attempts:2\n"
            File(rootfs, "etc/resolv.conf").writeText(text)
            appendLog(logFile(), "resolv.conf updated (${dns.size} servers)")
        } catch (e: Exception) {
            Log.w(TAG, "resolv.conf update failed", e)
        }
    }

    private fun logFile(): File {
        val dir = File(filesDir, "logs").apply { mkdirs() }
        return File(dir, "dsh.log")
    }

    private fun appendLog(file: File, text: String) {
        val line = "[${SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())}] $text\n"
        runCatching { LogFiles.append(file, line, LogFiles.MAX_DSH_LOG) }
    }

    private fun redact(line: String): String =
        line.replace(Regex("""(?i)(token=)[A-Za-z0-9._~%\-]+"""), "$1***")
            .replace(Regex("""(?i)(Bearer\s+)[A-Za-z0-9._~%\-]+"""), "$1***")

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(CHANNEL_ID, "DSH Lite 引擎", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopPending = PendingIntent.getService(
            this, 1, Intent(this, DshService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val settingsPending = PendingIntent.getActivity(
            this, 2, Intent(this, SettingsActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("DSH Lite")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_menu_preferences, "设置", settingsPending)
            .addAction(android.R.drawable.ic_media_pause, "停止", stopPending)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    companion object {
        const val ACTION_START = "com.dshlite.preview.action.START"
        const val ACTION_STOP = "com.dshlite.preview.action.STOP"
        const val ACTION_SYNC_WAKE = "com.dshlite.preview.action.SYNC_WAKE"
        const val PREF_KEEP_AWAKE = "keep_awake"
        private const val CHANNEL_ID = "dsh_engine"
        private const val NOTIF_ID = 1
        private const val TAG = "DshService"
        private const val TOKEN_TIMEOUT_MS = 300_000L
        private const val PORT_TIMEOUT_MS = 120_000L
    }
}
