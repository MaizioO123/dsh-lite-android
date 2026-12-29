package com.dshlite.preview

/**
 * Parses the bundled landlock-run probe output. Kept free of Android types so
 * it can be covered by plain JVM unit tests.
 *
 * `landlock-run --probe` prints "landlock: fully enforced" or
 * "landlock: partially enforced (older ABI)" and exits 0 when usable. An
 * unsupported/disabled kernel prints "landlock is not enforced..." and exits
 * 125. The probe process is spawned as a child so an Android seccomp kill
 * cannot take the app itself down.
 */
object SandboxProbeOutput {
    fun available(exitCode: Int, output: String): Boolean {
        if (exitCode != 0) return false
        val text = output.lowercase()
        return text.contains("enforced") && !text.contains("not enforced")
    }

    fun summary(exitCode: Int, output: String): String {
        val first = output.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
        return first ?: "exit=$exitCode"
    }
}
