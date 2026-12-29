package com.dshlite.preview

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Looper
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** One-shot location read. Never requests background location. */
object LocationReader {
    fun query(context: Context, args: JSONObject): String {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: throw ToolFailureException("此设备不支持定位")
        val timeoutMs = args.optInt("timeout_ms", 8000).coerceIn(2000, 12000)
        val hasFine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val hasCoarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) {
            throw PermissionRequiredException(
                DataPermissions.KEY_LOCATION,
                DataPermissions.deniedMessage(context, DataPermissions.KEY_LOCATION),
            )
        }
        try {
            val enabled = lm.getProviders(true)
            val preferred = if (hasFine) {
                listOf(
                    LocationManager.GPS_PROVIDER,
                    LocationManager.NETWORK_PROVIDER,
                    LocationManager.PASSIVE_PROVIDER,
                )
            } else {
                listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            }
            val provider = preferred.firstOrNull { it in enabled } ?: enabled.firstOrNull()
            val last: Location? = (enabled + preferred).distinct()
                .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
                .maxByOrNull { it.time }
            var fresh: Location? = null
            if (provider != null && provider != LocationManager.PASSIVE_PROVIDER) {
                fresh = currentFix(lm, provider, timeoutMs)
            }
            val loc = fresh ?: last
            if (loc == null) {
                return "无法获取位置：系统定位可能未开启，或当前没有可用的定位提供者。请确认系统定位已开启后重试。"
            }
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            return buildString {
                append("当前位置（只读，单次定位）：\n")
                append("纬度: ").append(String.format(Locale.US, "%.6f", loc.latitude)).append('\n')
                append("经度: ").append(String.format(Locale.US, "%.6f", loc.longitude)).append('\n')
                append("精度: 约 ").append(loc.accuracy.toInt().coerceAtLeast(0)).append(" 米").append('\n')
                if (loc.hasAltitude()) {
                    append("海拔: ").append(String.format(Locale.US, "%.1f", loc.altitude)).append(" 米").append('\n')
                }
                append("来源: ").append(loc.provider ?: "未知")
                append("，").append(if (fresh != null) "刚获取" else "最近已知位置").append('\n')
                append("位置时间: ").append(fmt.format(Date(loc.time)))
            }
        } catch (e: PermissionRequiredException) {
            throw e
        } catch (e: SecurityException) {
            throw PermissionRequiredException(
                DataPermissions.KEY_LOCATION,
                DataPermissions.deniedMessage(context, DataPermissions.KEY_LOCATION),
            )
        } catch (e: ToolFailureException) {
            throw e
        } catch (e: Exception) {
            throw ToolFailureException("获取位置失败：${e.message ?: "未知错误"}")
        }
    }

    // Callers already checked ACCESS_FINE/COARSE_LOCATION and catch SecurityException.
    @SuppressLint("MissingPermission")
    private fun currentFix(lm: LocationManager, provider: String, timeoutMs: Int): Location? {
        val holder = AtomicReference<Location?>(null)
        val latch = CountDownLatch(1)
        if (Build.VERSION.SDK_INT >= 30) {
            val executor = Executors.newSingleThreadExecutor()
            val cancel = CancellationSignal()
            try {
                @Suppress("DEPRECATION")
                lm.getCurrentLocation(provider, cancel, executor) { location ->
                    if (location != null) {
                        holder.set(location)
                        latch.countDown()
                    }
                }
                if (!latch.await(timeoutMs.toLong(), TimeUnit.MILLISECONDS)) {
                    runCatching { cancel.cancel() }
                }
            } catch (_: Exception) {
                // fall through to last-known fallback
            } finally {
                executor.shutdownNow()
            }
            return holder.get()
        }
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                holder.set(location)
                latch.countDown()
            }
        }
        return try {
            @Suppress("DEPRECATION")
            lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            latch.await(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            holder.get()
        } catch (_: Exception) {
            null
        } finally {
            runCatching { lm.removeUpdates(listener) }
        }
    }
}
