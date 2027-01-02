// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Test

class QrSsoOriginRewriteTest {
    @Test fun preservesCanonicalPublicHttpsApproveUrl() {
        val url = "https://music.example.com/?tv_pair=abc123"
        val stalePublic = "https://old.example.com"
        assertEquals(url, rewriteOriginIfNeeded(url, stalePublic))
    }

    @Test fun rewritesInternalHttpAndSingleLabelUrlsToPublicOrigin() {
        val pub = "https://music.example.com"
        assertEquals(
            "https://music.example.com/?tv_pair=abc",
            rewriteOriginIfNeeded("http://192.0.2.10:8090/?tv_pair=abc", pub),
        )
        assertEquals(
            "https://music.example.com/?tv_pair=def",
            rewriteOriginIfNeeded("http://cevlon-hub:8090/?tv_pair=def", pub),
        )
        assertEquals(
            "https://music.example.com/?tv_pair=ghi",
            rewriteOriginIfNeeded("https://cevlon-hub:8090/?tv_pair=ghi", pub),
        )
        assertEquals(
            "https://music.example.com/pair?code=ABCD-12",
            rewriteOriginIfNeeded("https://localhost:8090/pair?code=ABCD-12", pub),
        )
    }

    @Test fun keepsOriginalWhenPublicOriginBlank() {
        val url = "http://192.0.2.10:8090/?tv_pair=xyz"
        assertEquals(url, rewriteOriginIfNeeded(url, ""))
    }

    @Test fun rewritesRfc1918AndCgnatHttpsUrls() {
        val pub = "https://music.example.com"
        val rfc1918 = listOf(10, 0, 0, 5).joinToString(".")
        val cgnat = listOf(100, 64, 0, 5).joinToString(".")
        val lan = listOf(192, 168, 1, 50).joinToString(".")
        assertEquals("$pub/?tv_pair=1", rewriteOriginIfNeeded("https://$rfc1918:8090/?tv_pair=1", pub))
        assertEquals("$pub/?tv_pair=2", rewriteOriginIfNeeded("https://$cgnat:8090/?tv_pair=2", pub))
        assertEquals("$pub/?tv_pair=3", rewriteOriginIfNeeded("https://$lan:8090/?tv_pair=3", pub))
    }
}
