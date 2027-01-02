package com.dshlite.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateManifestTest {
    @Test
    fun parsesAValidManifest() {
        val release = UpdateManifest.parse(manifestJson(versionCode = 29, versionName = "0.13.4"))

        assertEquals(29, release.versionCode)
        assertEquals("0.13.4", release.versionName)
        assertEquals("test notes", release.releaseNotes)
        assertEquals("https://github.com/MaizioO123/dsh-lite-android/releases/tag/v0.13.4", release.releaseUrl)
        val arm64 = release.assetFor("arm64-v8a")!!
        assertEquals("DSH-Lite-0.13.4-arm64.apk", arm64.name)
        assertEquals(181_984_094L, arm64.size)
        assertEquals("bb3286da69f69e35639a04fbcb617e1bd9c114a92e86bd5a29068122387b19e9", arm64.sha256)
        assertEquals("x86_64", release.assetFor("x86_64")!!.abi)
    }

    @Test
    fun rejectsMalformedManifests() {
        val valid = manifestJson(versionCode = 29, versionName = "0.13.4")
        val broken = listOf(
            "{broken",
            valid.replace("\"schema\": 1", "\"schema\": 2"),
            valid.replace("\"versionCode\": 29", "\"versionCode\": 0"),
            valid.replace("\"versionName\": \"0.13.4\"", "\"versionName\": \"\""),
            valid.replace("\"arm64-v8a\"", "\"mips\""),
            valid.replace("DSH-Lite-0.13.4-arm64.apk", "../DSH-Lite-0.13.4-arm64.apk"),
            valid.replace("DSH-Lite-0.13.4-arm64.apk", "DSH-Lite-0.13.4-arm64.zip"),
            valid.replace("bb3286da69f69e35639a04fbcb617e1bd9c114a92e86bd5a29068122387b19e9", "not-a-hash"),
            valid.replace("\"size\": 181984094", "\"size\": 0"),
            valid.replace("\"assets\"", "\"assetList\""),
        )
        for (bad in broken) {
            assertThrows(IllegalArgumentException::class.java) { UpdateManifest.parse(bad) }
        }
    }

    @Test
    fun evaluatesVersionsAbisAndTrustedDownloadUrls() {
        val release = UpdateManifest.parse(manifestJson(versionCode = 29, versionName = "0.13.4"))
        val available = UpdateChecker.evaluate(release, 28, "0.13.3", "arm64-v8a", debuggable = false)
        assertTrue(available is UpdateCheckResult.Available)
        assertEquals("arm64-v8a", (available as UpdateCheckResult.Available).asset.abi)

        val upToDate = UpdateChecker.evaluate(release, 29, "0.13.4", "arm64-v8a", debuggable = false)
        assertTrue(upToDate is UpdateCheckResult.UpToDate)

        val missingAbi = UpdateChecker.evaluate(release, 28, "0.13.3", "armeabi-v7a", debuggable = false)
        assertTrue(missingAbi is UpdateCheckResult.Failure)

        val untrusted = release.copy(
            assets = release.assets.mapValues { (_, asset) ->
                asset.copy(url = "http://example.com/DSH-Lite-0.13.4-${asset.abi}.apk")
            },
        )
        val rejected = UpdateChecker.evaluate(untrusted, 28, "0.13.3", "arm64-v8a", debuggable = false)
        assertTrue(rejected is UpdateCheckResult.Failure)
        val debugOk = UpdateChecker.evaluate(untrusted, 28, "0.13.3", "arm64-v8a", debuggable = true)
        assertTrue(debugOk is UpdateCheckResult.Failure)
    }

    @Test
    fun onlyTrustsTheProjectDomainsAndDebugLoopback() {
        assertTrue(UpdateConfig.isTrustedManifestUrl(UpdateConfig.RELEASE_MANIFEST_URL, debuggable = false))
        assertFalse(UpdateConfig.isTrustedManifestUrl("http://maizioo123.github.io/dsh-lite-android/update.json", debuggable = false))
        assertFalse(UpdateConfig.isTrustedManifestUrl("https://example.com/update.json", debuggable = false))

        val github = "https://github.com/MaizioO123/dsh-lite-android/releases/download/v0.13.4/DSH-Lite-0.13.4-arm64.apk"
        assertTrue(UpdateConfig.isTrustedAssetUrl(github, debuggable = false))
        assertFalse(UpdateConfig.isTrustedAssetUrl(github.replace("https://", "http://"), debuggable = false))
        assertFalse(UpdateConfig.isTrustedAssetUrl("https://github.com/someone/else/releases/download/v1/x.apk", debuggable = false))
        assertFalse(UpdateConfig.isTrustedAssetUrl("https://example.com/x.apk", debuggable = false))
        assertTrue(UpdateConfig.isTrustedAssetUrl("https://maizioo123.github.io/dsh-lite-android/DSH-Lite.apk", debuggable = false))

        assertTrue(UpdateConfig.isTrustedAssetUrl("http://127.0.0.1:8765/test.apk", debuggable = true))
        assertFalse(UpdateConfig.isTrustedAssetUrl("http://127.0.0.1:8765/test.apk", debuggable = false))
        assertFalse(UpdateConfig.isTrustedAssetUrl("http://example.com/test.apk", debuggable = true))
    }

    @Test
    fun appliesTheAutoCheckThrottleAndFailureRetry() {
        val now = 1_800_000_000_000L
        val day = UpdatePolicy.CHECK_INTERVAL_MS
        val fourHours = UpdatePolicy.RETRY_AFTER_FAILURE_MS

        assertTrue(UpdatePolicy.isAutoCheckDue(now, lastChecked = null, lastAttempt = null))
        assertFalse(UpdatePolicy.isAutoCheckDue(now, lastChecked = now - day + 1, lastAttempt = null))
        assertTrue(UpdatePolicy.isAutoCheckDue(now, lastChecked = now - day, lastAttempt = null))
        assertFalse(UpdatePolicy.isAutoCheckDue(now, lastChecked = now - day, lastAttempt = now - fourHours + 1))
        assertTrue(UpdatePolicy.isAutoCheckDue(now, lastChecked = now - day, lastAttempt = now - fourHours))
        assertFalse(UpdatePolicy.isAutoCheckDue(now, lastChecked = null, lastAttempt = now - 1))
    }

    private fun manifestJson(versionCode: Int, versionName: String): String = """
        {
          "schema": 1,
          "versionCode": $versionCode,
          "versionName": "$versionName",
          "releaseNotes": "test notes",
          "releaseUrl": "https://github.com/MaizioO123/dsh-lite-android/releases/tag/v$versionName",
          "assets": {
            "arm64-v8a": {
              "name": "DSH-Lite-$versionName-arm64.apk",
              "url": "https://github.com/MaizioO123/dsh-lite-android/releases/download/v$versionName/DSH-Lite-$versionName-arm64.apk",
              "size": 181984094,
              "sha256": "bb3286da69f69e35639a04fbcb617e1bd9c114a92e86bd5a29068122387b19e9"
            },
            "x86_64": {
              "name": "DSH-Lite-$versionName-x86_64.apk",
              "url": "https://github.com/MaizioO123/dsh-lite-android/releases/download/v$versionName/DSH-Lite-$versionName-x86_64.apk",
              "size": 191653561,
              "sha256": "4ff1fad38a0ccaa2c18f7ecd7d066c3c6990d95c5c66506ceb7075ce6b6d781e"
            }
          }
        }
    """.trimIndent()
}
