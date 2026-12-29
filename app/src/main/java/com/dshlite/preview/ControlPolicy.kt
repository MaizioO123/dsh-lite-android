package com.dshlite.preview

import android.content.Context

/**
 * User-configurable phone-control policy:
 * - per-app block list (in addition to the built-in sensitive apps);
 * - optional allow-list mode (only listed packages are controllable);
 * - which action categories require the native per-action confirmation.
 *
 * Safe defaults: no extra blocks, allow-list mode off, all four categories
 * require confirmation. Built-in sensitive apps can never be allow-listed.
 */
object ControlPolicy {
    private const val PREFS = "dsh_lite_control_policy"
    private const val KEY_BLOCKLIST = "blocklist"
    private const val KEY_ALLOWLIST = "allowlist"
    private const val KEY_ALLOWLIST_MODE = "allowlist_mode"

    enum class Category(val key: String, val label: String, val defaultRequired: Boolean = true) {
        SCREENSHOT("confirm_screenshot", "截图"),
        TOUCH("confirm_touch", "点击 / 滑动"),
        INPUT("confirm_input", "文本输入"),
        NAVIGATION("confirm_navigation", "系统按键 / 打开应用"),
    }

    data class Decision(val blocked: Boolean, val reason: String = "")

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun blockedPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_BLOCKLIST, emptySet())?.toSet() ?: emptySet()

    fun allowedPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_ALLOWLIST, emptySet())?.toSet() ?: emptySet()

    fun allowlistMode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ALLOWLIST_MODE, false)

    fun setBlockedPackages(context: Context, packages: Set<String>) {
        prefs(context).edit().putStringSet(KEY_BLOCKLIST, packages.toSet()).apply()
    }

    fun setAllowedPackages(context: Context, packages: Set<String>) {
        prefs(context).edit().putStringSet(KEY_ALLOWLIST, packages.toSet()).apply()
    }

    fun setAllowlistMode(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ALLOWLIST_MODE, enabled).apply()
    }

    fun requiresConfirmation(context: Context, tool: String): Boolean {
        val category = categoryFor(tool) ?: return true
        return prefs(context).getBoolean(category.key, category.defaultRequired)
    }

    fun setRequiresConfirmation(context: Context, category: Category, required: Boolean) {
        prefs(context).edit().putBoolean(category.key, required).apply()
    }

    fun evaluate(context: Context, pkg: String): Decision =
        decide(
            pkg = pkg,
            defaultBlocked = SensitiveRules.isBlockedPackage(pkg),
            userBlocked = blockedPackages(context),
            allowlistMode = allowlistMode(context),
            allowlist = allowedPackages(context),
        )

    fun categoryFor(tool: String): Category? = when (tool) {
        "screen_shot" -> Category.SCREENSHOT
        "tap", "swipe" -> Category.TOUCH
        "input_text" -> Category.INPUT
        "press_key", "open_app" -> Category.NAVIGATION
        else -> null
    }

    fun confirmationSummary(context: Context): String =
        Category.entries.joinToString("；") { category ->
            val on = requiresConfirmation(context, categoryKeyTool(category))
            "${category.label}=${if (on) "确认" else "免确认"}"
        }

    // Stable tool names for category lookup in the summary.
    private fun categoryKeyTool(category: Category): String = when (category) {
        Category.SCREENSHOT -> "screen_shot"
        Category.TOUCH -> "tap"
        Category.INPUT -> "input_text"
        Category.NAVIGATION -> "press_key"
    }

    private fun decide(
        pkg: String,
        defaultBlocked: Boolean,
        userBlocked: Set<String>,
        allowlistMode: Boolean,
        allowlist: Set<String>,
    ): Decision {
        if (defaultBlocked) return Decision(true, "应用 $pkg 属于内置的敏感/禁止应用")
        if (pkg in userBlocked) return Decision(true, "应用 $pkg 在用户禁止清单中")
        if (allowlistMode) {
            if (pkg.isBlank()) return Decision(true, "当前应用包名未知，不在允许清单内")
            if (pkg !in allowlist) return Decision(true, "应用 $pkg 不在用户允许清单中")
        }
        return Decision(false)
    }
}
