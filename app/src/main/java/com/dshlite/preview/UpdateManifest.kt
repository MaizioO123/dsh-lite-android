package com.dshlite.preview

import android.content.Context
import android.content.pm.ApplicationInfo
import org.json.JSONException
import org.json.JSONObject
import java.net.URI

data class UpdateAsset(
    val abi: String,
    val name: String,
    val url: String,
    val size: Long,
    val sha256: String,
)

data class UpdateRelease(
    val versionCode: Int,
    val versionName: String,
    val releaseNotes: String,
    val releaseUrl: String,
    val assets: Map<String, UpdateAsset>,
) {
    fun assetFor(abi: String?): UpdateAsset? = abi?.let { assets[it] }
}

/**
 * Static update manifest hosted with the GitHub Pages site (docs/update.json).
 * It is intentionally small: the APK itself is still verified by size, SHA-256,
 * package name, version code and signing certificate before installation.
 */
object UpdateManifest {
    const val SCHEMA = 1
    val ABIS = listOf("arm64-v8a", "x86_64")
    private const val MAX_ASSET_BYTES = 512L * 1024 * 1024
    private val SHA256 = Regex("[0-9a-fA-F]{64}")

    fun parse(text: String): UpdateRelease {
        val root = try {
            JSONObject(text)
        } catch (e: JSONException) {
            throw IllegalArgumentException("更新清单不是有效 JSON", e)
        }
        if (root.optInt("schema", -1) != SCHEMA) {
            throw IllegalArgumentException("不支持的更新清单版本")
        }
        val versionCode = root.optInt("versionCode", -1)
        if (versionCode <= 0) throw IllegalArgumentException("更新清单缺少版本号")
        val versionName = root.optString("versionName", "").trim()
        if (versionName.isEmpty()) throw IllegalArgumentException("更新清单缺少版本名称")
        val assetsObject = root.optJSONObject("assets")
            ?: throw IllegalArgumentException("更新清单缺少 assets")
        val assets = LinkedHashMap<String, UpdateAsset>()
        for (abi in ABIS) {
            val obj = assetsObject.optJSONObject(abi)
                ?: throw IllegalArgumentException("更新清单缺少 $abi 安装包")
            assets[abi] = parseAsset(abi, obj)
        }
        return UpdateRelease(
            versionCode = versionCode,
            versionName = versionName,
            releaseNotes = root.optString("releaseNotes", ""),
            releaseUrl = root.optString("releaseUrl", ""),
            assets = assets,
        )
    }

    private fun parseAsset(abi: String, obj: JSONObject): UpdateAsset {
        val name = obj.optString("name", "").trim()
        if (name.isEmpty() || name.contains('/') || name.contains('\\') ||
            name == "." || name == ".." || !name.endsWith(".apk")
        ) {
            throw IllegalArgumentException("更新包文件名不合法")
        }
        val url = obj.optString("url", "").trim()
        if (url.isEmpty()) throw IllegalArgumentException("更新包缺少下载地址")
        val size = obj.optLong("size", 0)
        if (size <= 0 || size > MAX_ASSET_BYTES) throw IllegalArgumentException("更新包大小不合法")
        val sha256 = obj.optString("sha256", "")
        if (!SHA256.matches(sha256)) throw IllegalArgumentException("更新包缺少有效 SHA-256")
        return UpdateAsset(abi, name, url, size, sha256.lowercase())
    }
}

object UpdatePolicy {
    const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
    const val RETRY_AFTER_FAILURE_MS = 4L * 60 * 60 * 1000

    /** Same model as the DSH Go updater: success throttle and failure retry are separate. */
    fun isAutoCheckDue(
        now: Long,
        lastChecked: Long?,
        lastAttempt: Long?,
        interval: Long = CHECK_INTERVAL_MS,
        retry: Long = RETRY_AFTER_FAILURE_MS,
    ): Boolean {
        val checkedOk = lastChecked == null || now - lastChecked >= interval
        val attemptOk = lastAttempt == null || now - lastAttempt >= retry
        return checkedOk && attemptOk
    }
}

object UpdateConfig {
    const val RELEASE_MANIFEST_URL =
        "https://maizioo123.github.io/dsh-lite-android/update.json"
    private const val GITHUB_HOST = "github.com"
    private const val GITHUB_RELEASE_PATH = "/MaizioO123/dsh-lite-android/releases/download/"
    private const val PAGES_HOST = "maizioo123.github.io"
    private const val PAGES_PATH = "/dsh-lite-android/"
    private const val DEBUG_PREFS = "dsh_update_debug"
    private const val DEBUG_MANIFEST_KEY = "manifest_url"
    private val LOCAL_HOSTS = setOf("127.0.0.1", "localhost", "10.0.2.2")

    fun isDebuggable(context: Context): Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /**
     * Release builds always use the Pages manifest. Debug builds may point at
     * a local HTTP manifest through a private preference so the full flow can
     * be exercised with two differently versioned APKs on an emulator.
     */
    fun manifestUrl(context: Context): String {
        if (isDebuggable(context)) {
            val override = context.getSharedPreferences(DEBUG_PREFS, Context.MODE_PRIVATE)
                .getString(DEBUG_MANIFEST_KEY, null)
            if (!override.isNullOrBlank()) return override.trim()
        }
        return RELEASE_MANIFEST_URL
    }

    fun isTrustedManifestUrl(url: String, debuggable: Boolean): Boolean {
        if (url == RELEASE_MANIFEST_URL) return true
        if (!debuggable) return false
        val uri = parse(url) ?: return false
        return uri.scheme in setOf("http", "https") && uri.host?.lowercase() in LOCAL_HOSTS
    }

    fun isTrustedAssetUrl(url: String, debuggable: Boolean): Boolean {
        val uri = parse(url) ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        val host = uri.host?.lowercase() ?: return false
        if (debuggable && host in LOCAL_HOSTS) return scheme == "http" || scheme == "https"
        if (scheme != "https") return false
        val path = uri.path ?: return false
        return (host == GITHUB_HOST && path.startsWith(GITHUB_RELEASE_PATH)) ||
            (host == PAGES_HOST && path.startsWith(PAGES_PATH))
    }

    private fun parse(url: String): URI? = try {
        URI(url)
    } catch (_: Exception) {
        null
    }
}
