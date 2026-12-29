package com.dshlite.preview

/** Pure filename sanitization used by the download save dialog. */
object FileNames {
    fun sanitize(raw: String): String {
        var name = raw.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_").trim()
        name = name.trimStart('.').trim()
        if (name.length > 120) {
            val dot = name.lastIndexOf('.')
            val ext = if (dot > 0 && name.length - dot <= 12) name.substring(dot) else ""
            name = name.substring(0, 120 - ext.length) + ext
        }
        return name
    }
}
