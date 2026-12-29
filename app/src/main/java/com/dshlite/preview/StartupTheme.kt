package com.dshlite.preview

import android.content.Context
import android.content.res.Configuration
import java.io.File

/**
 * Resolves the dark/light appearance for the native startup overlay.
 *
 * DSH stores ui-theme.preference in its user-settings Cordis patch. For the
 * bundled web profile that is normally root/.dsh/profiles/web/cordis.patch.yml;
 * a Harness-home override lives in root/.dsh/cordis.patch.yml and wins when it
 * declares the ui-theme row. Without a stored preference DSH defaults to
 * "system", so the Android night-mode configuration is used.
 */
object StartupTheme {
    private val ROW_ID = Regex("""^\s*-\s+id:\s*['"]?ui-theme['"]?\s*(?:#.*)?$""")
    private val PREFERENCE = Regex("""^\s*preference:\s*['"]?(dark|light|system)['"]?\s*(?:#.*)?$""", RegexOption.IGNORE_CASE)

    fun isDark(context: Context): Boolean {
        return try {
            var preference: String? = null
            fun readBase(base: File) {
                parsePreference(File(base, "profiles/web/cordis.patch.yml"))?.let { preference = it }
                parsePreference(File(base, "cordis.patch.yml"))?.let { preference = it }
            }
            val userBase = UserData.dshDir(context)
            val userHasPatch = File(userBase, "profiles/web/cordis.patch.yml").isFile ||
                File(userBase, "cordis.patch.yml").isFile
            if (userHasPatch) {
                readBase(userBase)
            } else {
                // Pre-migration / legacy location inside the runtime rootfs.
                readBase(File(RuntimeInstaller.rootfsDir(context), "root/.dsh"))
            }
            when (preference) {
                "dark" -> true
                "light" -> false
                else -> systemIsDark(context)
            }
        } catch (_: Exception) {
            systemIsDark(context)
        }
    }

    private fun systemIsDark(context: Context): Boolean {
        val mode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    internal fun parsePreference(file: File): String? {
        if (!file.isFile) return null
        val lines = runCatching { file.readLines() }.getOrNull() ?: return null
        var i = 0
        while (i < lines.size) {
            if (!ROW_ID.matches(lines[i])) {
                i++
                continue
            }
            val itemIndent = lines[i].length - lines[i].trimStart().length
            var j = i + 1
            while (j < lines.size) {
                val raw = lines[j]
                val trimmed = raw.trimStart()
                val indent = raw.length - trimmed.length
                if (trimmed.isNotEmpty() && !trimmed.startsWith("#") && indent <= itemIndent) break
                PREFERENCE.find(trimmed)?.let { return it.groupValues[1].lowercase() }
                j++
            }
            i = j
        }
        return null
    }
}
