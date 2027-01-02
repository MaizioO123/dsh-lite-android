package com.dshlite.preview

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

sealed interface UpdateCheckResult {
    data class Available(val release: UpdateRelease, val asset: UpdateAsset) : UpdateCheckResult
    data class UpToDate(val versionName: String, val versionCode: Int) : UpdateCheckResult
    data class Failure(val message: String) : UpdateCheckResult
}

object UpdateChecker {
    private const val TAG = "DshUpdate"
    private const val MAX_MANIFEST_BYTES = 256 * 1024
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000

    fun currentVersion(context: Context): Pair<Int, String> {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) {
            info.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            info.versionCode
        }
        return code to (info.versionName ?: "")
    }

    /** The ABI of the installed APK, not just the first ABI the device supports. */
    fun currentAbi(context: Context): String? {
        val libDir = context.applicationInfo.nativeLibraryDir
        val leaf = libDir?.trimEnd('/', '\\')?.substringAfterLast('/')?.substringAfterLast('\\')
        when (leaf) {
            "arm64", "arm64-v8a" -> return "arm64-v8a"
            "x86_64" -> return "x86_64"
        }
        return Build.SUPPORTED_ABIS.firstOrNull { it == "arm64-v8a" || it == "x86_64" }
    }

    /** Pure comparison/evaluation, exposed for JVM tests. */
    fun evaluate(
        release: UpdateRelease,
        currentVersionCode: Int,
        currentVersionName: String,
        abi: String?,
        debuggable: Boolean,
    ): UpdateCheckResult {
        if (release.versionCode <= currentVersionCode) {
            return UpdateCheckResult.UpToDate(currentVersionName, currentVersionCode)
        }
        val asset = release.assetFor(abi) ?: return UpdateCheckResult.Failure("没有适合本机的更新包")
        if (!UpdateConfig.isTrustedAssetUrl(asset.url, debuggable)) {
            return UpdateCheckResult.Failure("更新包下载地址不受信任")
        }
        return UpdateCheckResult.Available(release, asset)
    }

    /** Network check. Never throws; callers use the returned Failure for UI/logging. */
    fun check(context: Context): UpdateCheckResult {
        val debuggable = UpdateConfig.isDebuggable(context)
        val manifestUrl = UpdateConfig.manifestUrl(context)
        if (!UpdateConfig.isTrustedManifestUrl(manifestUrl, debuggable)) {
            return UpdateCheckResult.Failure("更新清单地址不受信任")
        }
        val (currentCode, currentName) = try {
            currentVersion(context)
        } catch (e: Throwable) {
            Log.w(TAG, "cannot read installed version: ${e.javaClass.simpleName}")
            return UpdateCheckResult.Failure("无法读取当前版本")
        }
        val text = try {
            fetchManifest(manifestUrl, "DSH-Lite/$currentName (Android)")
        } catch (e: Throwable) {
            Log.w(TAG, "manifest fetch failed: ${e.javaClass.simpleName}")
            return UpdateCheckResult.Failure("无法连接更新服务")
        }
        val release = try {
            UpdateManifest.parse(text)
        } catch (e: Throwable) {
            Log.w(TAG, "manifest parse failed: ${e.javaClass.simpleName}")
            return UpdateCheckResult.Failure("更新清单无效")
        }
        return evaluate(release, currentCode, currentName, currentAbi(context), debuggable)
    }

    private fun fetchManifest(url: String, userAgent: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", userAgent)
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (out.size() + n > MAX_MANIFEST_BYTES) {
                        throw IOException("manifest too large")
                    }
                    out.write(buffer, 0, n)
                }
                return out.toString(Charsets.UTF_8.name())
            }
        } finally {
            conn.disconnect()
        }
    }
}
