package com.dshlite.preview

/** Device/ROM hints used by the settings UI. Pure text decisions, easy to test. */
object DeviceHints {
    fun isVivoFamily(manufacturer: String): Boolean {
        val m = manufacturer.lowercase()
        return m.contains("vivo") || m.contains("iqoo")
    }

    fun shouldShowVivoA11yGuide(manufacturer: String, sdkInt: Int): Boolean =
        isVivoFamily(manufacturer) && sdkInt >= 33

    fun vivoA11yGuide(sdkInt: Int, autoRestoreEnabled: Boolean, autoRestoreGranted: Boolean): String {
        val head = "检测到 vivo / iQOO 设备（Android $sdkInt）。系统可能在离开无障碍详情页或应用退到后台时，" +
            "清空侧载应用的 DSH Lite 无障碍设置（Android 17 已复现）。"
        return if (autoRestoreEnabled && autoRestoreGranted) {
            "$head\n\n当前“自动恢复无障碍”已开启，引擎运行时会自动写回并重新绑定。系统无障碍页可能短暂显示关闭，" +
                "以实际绑定/手机操控是否可用为准；要真正关闭无障碍，请先在 DSH Lite 设置页关闭自动恢复。"
        } else {
            "$head\n\n手动重新开启可能被系统打回。请开启下方“自动恢复无障碍”并授予 WRITE_SECURE_SETTINGS" +
                "（可用 ADB 命令或 Shizuku），然后保持引擎运行；否则重启/切到后台后需要重新设置。"
        }
    }
}
