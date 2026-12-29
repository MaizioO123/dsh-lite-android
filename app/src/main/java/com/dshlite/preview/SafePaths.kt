package com.dshlite.preview

/** Normalizes relative paths used by the SAF shared-files tool. */
object SafePaths {
    fun cleanRelativePath(raw: String): String {
        val parts = raw.trim().split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.any { it == ".." }) throw ToolFailureException("路径不允许包含 ..")
        return parts.joinToString("/")
    }
}
