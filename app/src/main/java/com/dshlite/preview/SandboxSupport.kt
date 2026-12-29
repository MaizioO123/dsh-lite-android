package com.dshlite.preview

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Detects whether DSH's bundled Linux Landlock launcher can enforce file rules
 * on this device. Android 16 GKI kernels ship Landlock and the Android 16
 * seccomp policy allows its syscalls; Android 15 and older generally do not.
 *
 * The probe is executed as a child process so a seccomp kill on a device
 * without Landlock cannot terminate the app. When Landlock is unavailable we
 * keep DSH's previous posture: DSH_PERMISSION_MODE=danger-full-access with
 * approvals still set to ask.
 */
object SandboxSupport {
    const val SANDBOX_MODE = "workspace-write"
    const val FALLBACK_MODE = "danger-full-access"

    /** Guest mount point of the app's nativeLibraryDir (PRoot loader lives there). */
    const val GUEST_NATIVE_DIR = "/.dsh-lite-native"

    /** Generated sandbox runner inside the guest rootfs. */
    const val RUNNER_GUEST_PATH = "/opt/dsh-lite/bin/sandbox-runner"

    data class Probe(val available: Boolean, val detail: String)

    private const val PROBE_TIMEOUT_MS = 5000L

    fun launcher(rootfs: File, abi: String): File {
        val pkg = when (abi) {
            "arm64-v8a" -> "node-addon-system-linux-arm64"
            "x86_64" -> "node-addon-system-linux-x64"
            else -> return File(rootfs, "unsupported-abi")
        }
        return File(rootfs, "opt/dsh/node_modules/@deepseek-ai/$pkg/bin/landlock-run")
    }

    fun probe(context: Context): Probe {
        val abi = runCatching { RuntimeInstaller.detectAbi() }.getOrNull()
            ?: return Probe(false, "unknown ABI")
        val rootfs = RuntimeInstaller.rootfsDir(context)
        val launcher = launcher(rootfs, abi)
        if (!launcher.isFile) return Probe(false, "landlock-run launcher missing")
        if (!launcher.canExecute() && !launcher.setExecutable(true, false)) {
            return Probe(false, "landlock-run is not executable")
        }
        return try {
            val pb = ProcessBuilder(launcher.absolutePath, "--probe")
            pb.redirectErrorStream(true)
            val p = pb.start()
            val out = StringBuilder()
            val reader = Thread {
                runCatching {
                    p.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            if (out.length < 2000) out.append(line).append('\n')
                        }
                    }
                }
            }.apply {
                isDaemon = true
                name = "landlock-probe-reader"
                start()
            }
            if (!p.waitFor(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
                reader.join(500)
                return Probe(false, "landlock probe timed out")
            }
            reader.join(500)
            val text = out.toString()
            Probe(
                available = SandboxProbeOutput.available(p.exitValue(), text),
                detail = SandboxProbeOutput.summary(p.exitValue(), text),
            )
        } catch (e: Exception) {
            Probe(false, "probe failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}
