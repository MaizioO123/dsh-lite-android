package com.dshlite.preview

import org.json.JSONObject

/**
 * Metadata for one runtime rootfs (the Ubuntu/Node/DSH guest tree).
 *
 * For imported packs the same shape as the bundled runtime/manifest.json is
 * used. A pack only replaces the rootfs; the native PRoot libraries stay with
 * the APK, so ABI must match the device.
 */
data class RuntimeSpec(
    val schema: Int,
    val runtimeVersion: String,
    val abi: String,
    val dshVersion: String,
    val nodeVersion: String,
    val ubuntuVersion: String,
    val prootVersion: String,
    val rootfs: String,
    val rootfsSha256: String,
    val rootfsBytes: Long,
) {
    /** Returns a user-facing error, or null when this spec is valid for [expectedAbi]. */
    fun validate(expectedAbi: String): String? {
        if (schema != 1) return "不支持的运行时包格式（schema=$schema）"
        if (abi != expectedAbi) return "运行时包 ABI 不匹配：包为 $abi，设备需要 $expectedAbi"
        if (dshVersion.isBlank() || nodeVersion.isBlank() || runtimeVersion.isBlank()) {
            return "运行时包缺少版本信息"
        }
        if (ROOTFS_NAME.matchEntire(rootfs) == null) {
            return "运行时包的 rootfs 文件名不合法"
        }
        if (SHA256.matchEntire(rootfsSha256) == null) return "运行时包的 SHA-256 不合法"
        if (rootfsBytes <= 0) return "运行时包缺少 rootfs 大小"
        return null
    }

    fun toJson(): String = JSONObject().apply {
        put("schema", schema)
        put("runtimeVersion", runtimeVersion)
        put("abi", abi)
        put("dshVersion", dshVersion)
        put("nodeVersion", nodeVersion)
        put("ubuntuVersion", ubuntuVersion)
        put("prootVersion", prootVersion)
        put("rootfs", rootfs)
        put("rootfsSha256", rootfsSha256)
        put("rootfsBytes", rootfsBytes)
    }.toString(2)

    companion object {
        private val ROOTFS_NAME = Regex("""[A-Za-z0-9._-]+\.tar\.xz""")
        private val SHA256 = Regex("""[0-9a-fA-F]{64}""")

        fun parse(json: String): RuntimeSpec {
            val o = JSONObject(json)
            return RuntimeSpec(
                schema = o.optInt("schema", -1),
                runtimeVersion = o.optString("runtimeVersion"),
                abi = o.optString("abi"),
                dshVersion = o.optString("dshVersion"),
                nodeVersion = o.optString("nodeVersion"),
                ubuntuVersion = o.optString("ubuntuVersion"),
                prootVersion = o.optString("prootVersion"),
                rootfs = o.optString("rootfs"),
                rootfsSha256 = o.optString("rootfsSha256").lowercase(),
                rootfsBytes = o.optLong("rootfsBytes", -1L),
            )
        }
    }
}
