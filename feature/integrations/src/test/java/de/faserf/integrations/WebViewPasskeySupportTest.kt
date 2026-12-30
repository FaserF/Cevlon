// SPDX-License-Identifier: MIT
package de.faserf.integrations

import org.junit.Assert.assertEquals
import org.junit.Test

class WebViewPasskeySupportTest {
    @Test
    fun sanitizeUserAgent_stripsWebViewMarkers() {
        val raw = "Mozilla/5.0 (Linux; Android 15; Pixel 9 Build/AP4A; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/133.0.0.0 Mobile Safari/537.36"
        val expected = "Mozilla/5.0 (Linux; Android 15; Pixel 9 Build/AP4A) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"
        assertEquals(expected, WebViewPasskeySupport.sanitizeUserAgent(raw))
    }

    @Test
    fun sanitizeUserAgent_keepsCleanChromeUaUnchanged() {
        val clean = "Mozilla/5.0 (Linux; Android 15; Pixel 9) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"
        assertEquals(clean, WebViewPasskeySupport.sanitizeUserAgent(clean))
    }

    @Test
    fun sanitizeUserAgent_handlesNullAndBlank() {
        assertEquals("", WebViewPasskeySupport.sanitizeUserAgent(null))
        assertEquals("", WebViewPasskeySupport.sanitizeUserAgent(""))
        assertEquals("", WebViewPasskeySupport.sanitizeUserAgent("   "))
    }
}
