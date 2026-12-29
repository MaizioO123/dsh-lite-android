package com.dshlite.preview

/**
 * System settings in Android (e.g. ENABLED_ACCESSIBILITY_SERVICES,
 * ENABLED_NOTIFICATION_LISTENERS) store flattened ComponentName strings.
 * The platform accepts both "pkg/pkg.Service" and the short "pkg/.Service" form
 * and some ROMs/older versions persist the short form. Comparing raw strings
 * against the full form then reports a working service as disabled.
 */
object ComponentIds {
    fun matches(entry: String, packageName: String, className: String): Boolean {
        val trimmed = entry.trim()
        if (trimmed.isEmpty()) return false
        val sep = trimmed.indexOf('/')
        if (sep <= 0 || sep >= trimmed.length - 1) return false
        val pkg = trimmed.substring(0, sep)
        var cls = trimmed.substring(sep + 1)
        if (cls.startsWith(".")) cls = pkg + cls
        return pkg.equals(packageName, ignoreCase = true) &&
            cls.equals(className, ignoreCase = true)
    }

    fun extractClass(entry: String): String? {
        val trimmed = entry.trim()
        val sep = trimmed.indexOf('/')
        if (sep <= 0 || sep >= trimmed.length - 1) return null
        val pkg = trimmed.substring(0, sep)
        val cls = trimmed.substring(sep + 1)
        return if (cls.startsWith(".")) pkg + cls else cls
    }
}
