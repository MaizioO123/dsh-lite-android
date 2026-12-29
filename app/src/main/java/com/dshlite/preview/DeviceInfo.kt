package com.dshlite.preview

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import java.util.Locale
import java.util.TimeZone

/** Read-only snapshot of basic device state that needs no dangerous permissions. */
object DeviceInfo {
    fun collect(context: Context): String {
        val lines = ArrayList<String>()
        val res = context.resources
        val dm = res.displayMetrics
        lines += "设备品牌: ${Build.MANUFACTURER}"
        lines += "设备型号: ${Build.MODEL}"
        lines += "设备代号: ${Build.DEVICE}"
        lines += "Android 版本: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
        lines += "支持的 ABI: ${Build.SUPPORTED_ABIS.joinToString(", ")}"
        lines += "屏幕: ${dm.widthPixels}x${dm.heightPixels}, 密度 ${dm.densityDpi} dpi, 方向 ${if (res.configuration.orientation == 1) "竖屏" else "横屏"}"

        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (battery != null) {
            val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
            val status = when (battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
                BatteryManager.BATTERY_STATUS_CHARGING -> "充电中"
                BatteryManager.BATTERY_STATUS_DISCHARGING -> "放电中"
                BatteryManager.BATTERY_STATUS_FULL -> "已充满"
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "未充电"
                else -> "未知"
            }
            val temp = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            lines += "电池: ${if (pct >= 0) "$pct%" else "未知"}, 状态 $status" +
                if (temp != Int.MIN_VALUE) ", 温度 ${String.format(Locale.US, "%.1f", temp / 10f)}°C" else ""
        }

        val stat = StatFs(context.filesDir.absolutePath)
        lines += "存储: 总 ${gb(stat.totalBytes)}，可用 ${gb(stat.availableBytes)}"
        val am = context.getSystemService(ActivityManager::class.java)
        if (am != null) {
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            lines += "内存: 总 ${gb(mi.totalMem)}，可用 ${gb(mi.availMem)}"
        }

        val cm = context.getSystemService(ConnectivityManager::class.java)
        if (cm != null) {
            val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            val types = ArrayList<String>()
            if (caps != null) {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) types += "WiFi"
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) types += "移动网络"
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) types += "以太网"
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) types += "VPN"
            }
            lines += "网络: ${if (types.isEmpty()) "无网络" else types.joinToString("+")}" +
                ", ${if (cm.isActiveNetworkMetered) "计费网络" else "非计费网络"}"
        }

        val power = context.getSystemService(PowerManager::class.java)
        lines += "亮屏状态: ${if (power?.isInteractive == true) "亮屏" else "息屏"}"
        val uptimeSec = SystemClock.elapsedRealtime() / 1000
        lines += "开机时长: ${uptimeSec / 3600} 小时 ${(uptimeSec % 3600) / 60} 分钟"
        lines += "系统语言: ${Locale.getDefault().toLanguageTag()}"
        lines += "时区: ${TimeZone.getDefault().id}"
        lines += "App: ${context.packageName} 版本 ${appVersion(context)}"
        return lines.joinToString("\n")
    }

    private fun gb(bytes: Long): String = String.format(Locale.US, "%.2f GB", bytes / 1024.0 / 1024.0 / 1024.0)

    private fun appVersion(context: Context): String {
        return try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.versionName ?: "?"
        } catch (_: Exception) {
            "?"
        }
    }
}
