package com.dshlite.preview

import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/**
 * Origin and JS-bridge checks for the local DSH Lite WebView.
 */
object WebViewSecurity {
    private const val BRIDGE_TOKEN_BYTES = 32
    private val secureRandom = SecureRandom()

    /** A fresh 256-bit, URL-safe bridge secret for one WebView session. */
    fun newBridgeToken(): String {
        val bytes = ByteArray(BRIDGE_TOKEN_BYTES)
        secureRandom.nextBytes(bytes)
        return buildString(BRIDGE_TOKEN_BYTES * 2) {
            for (byte in bytes) {
                append(String.format(Locale.ROOT, "%02x", byte.toInt() and 0xFF))
            }
        }
    }

    fun bridgeTokenMatches(expected: String, provided: String?): Boolean {
        if (expected.isEmpty() || provided == null) return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            provided.toByteArray(Charsets.UTF_8),
        )
    }

    /**
     * The DSH UI origin is exactly http://127.0.0.1:<enginePort>. Ports are
     * part of an origin, so accepting any localhost port would let another
     * local server pose as the UI (and receive host-scoped cookies).
     */
    fun isDshUiUrl(rawUrl: String?, enginePort: Int): Boolean {
        if (rawUrl.isNullOrBlank() || enginePort !in 1..65535) return false
        return try {
            val uri = URI(rawUrl)
            uri.isAbsolute &&
                uri.scheme.equals("http", ignoreCase = true) &&
                uri.host == "127.0.0.1" &&
                uri.port == enginePort &&
                uri.rawUserInfo == null
        } catch (_: Exception) {
            false
        }
    }
}
