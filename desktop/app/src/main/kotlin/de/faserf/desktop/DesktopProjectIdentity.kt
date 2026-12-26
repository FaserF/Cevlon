// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import java.nio.charset.StandardCharsets

/** Runtime project identity loaded from bundled `app-identity.json` resource. */
object DesktopProjectIdentity {
    val displayName: String
    val slug: String
    val exeName: String
    val uriScheme: String
    val repoSlug: String
    val version: String

    init {
        val raw = runCatching {
            DesktopProjectIdentity::class.java.classLoader
                ?.getResourceAsStream("app-identity.json")
                ?.bufferedReader(StandardCharsets.UTF_8)
                ?.use { it.readText() }
        }.getOrNull().orEmpty()

        fun field(name: String, fallback: String): String {
            val regex = Regex(""""$name"\s*:\s*"([^"]*)"""")
            return regex.find(raw)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() } ?: fallback
        }

        displayName = field("displayName", "Cevlon")
        slug = field("slug", "cevlon")
        exeName = field("exeName", displayName)
        uriScheme = field("uriScheme", slug)
        repoSlug = field("repoSlug", "FaserF/cevlon")
        version = field("version", "0.8.9-dev0")
    }
}
