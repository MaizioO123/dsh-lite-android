package com.dshlite.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewSecurityTest {
    @Test
    fun acceptsOnlyTheExactLocalDshOrigin() {
        assertTrue(WebViewSecurity.isDshUiUrl("http://127.0.0.1:3080/?token=abc", 3080))
        assertTrue(WebViewSecurity.isDshUiUrl("HTTP://127.0.0.1:3080/", 3080))

        assertFalse(WebViewSecurity.isDshUiUrl("http://127.0.0.1:3081/", 3080))
        assertFalse(WebViewSecurity.isDshUiUrl("https://127.0.0.1:3080/", 3080))
        assertFalse(WebViewSecurity.isDshUiUrl("http://localhost:3080/", 3080))
        assertFalse(WebViewSecurity.isDshUiUrl("http://127.0.0.1/", 3080))
        assertFalse(WebViewSecurity.isDshUiUrl("http://127.0.0.1:3080@evil.example/", 3080))
        assertFalse(WebViewSecurity.isDshUiUrl("http://127.0.0.1:3080.evil.example/", 3080))
        assertFalse(WebViewSecurity.isDshUiUrl("http://127.0.0.1.evil.example:3080/", 3080))
        assertFalse(WebViewSecurity.isDshUiUrl("http://evil.example/?next=http://127.0.0.1:3080/", 3080))
        assertFalse(WebViewSecurity.isDshUiUrl("file://localhost/data/data/com.dshlite.preview/", 3080))
    }

    @Test
    fun rejectsMissingMalformedUrlsAndInvalidEnginePorts() {
        assertFalse(WebViewSecurity.isDshUiUrl(null, 3080))
        assertFalse(WebViewSecurity.isDshUiUrl("", 3080))
        assertFalse(WebViewSecurity.isDshUiUrl("   ", 3080))
        assertFalse(WebViewSecurity.isDshUiUrl("not a url", 3080))
        assertFalse(WebViewSecurity.isDshUiUrl("http://127.0.0.1:3080/ has spaces", 3080))
        assertFalse(WebViewSecurity.isDshUiUrl("http://127.0.0.1:3080/", 0))
        assertFalse(WebViewSecurity.isDshUiUrl("http://127.0.0.1:3080/", -1))
        assertFalse(WebViewSecurity.isDshUiUrl("http://127.0.0.1:70000/", 70000))
        assertFalse(WebViewSecurity.isDshUiUrl("http://user@127.0.0.1:3080/", 3080))
    }

    @Test
    fun bridgeTokensAreRandomHexSecrets() {
        val first = WebViewSecurity.newBridgeToken()
        val second = WebViewSecurity.newBridgeToken()
        assertEquals(64, first.length)
        assertTrue(Regex("[0-9a-f]{64}").matches(first))
        assertTrue(Regex("[0-9a-f]{64}").matches(second))
        assertNotEquals(first, second)
    }

    @Test
    fun bridgeTokenComparisonRequiresTheExactSecret() {
        val token = WebViewSecurity.newBridgeToken()
        assertTrue(WebViewSecurity.bridgeTokenMatches(token, token))
        assertFalse(WebViewSecurity.bridgeTokenMatches(token, null))
        assertFalse(WebViewSecurity.bridgeTokenMatches(token, ""))
        assertFalse(WebViewSecurity.bridgeTokenMatches(token, token.dropLast(1)))
        assertFalse(WebViewSecurity.bridgeTokenMatches(token, token.uppercase()))
        assertFalse(WebViewSecurity.bridgeTokenMatches("", token))
    }
}
