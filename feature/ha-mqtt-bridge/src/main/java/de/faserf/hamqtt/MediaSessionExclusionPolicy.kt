// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

/**
 * Pure-Kotlin filter excluding WhatsApp and Telegram voice messages from
 * platform MediaSession tracking and unified Now-Playing surfaces.
 */
object MediaSessionExclusionPolicy {
    val WHATSAPP_PACKAGES: Set<String> = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
    )

    val TELEGRAM_PACKAGES: Set<String> = setOf(
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.telegram.messenger.beta",
        "org.telegram.plus",
        "org.thunderdog.challegram",
        "tw.nekomimi.nekogram",
    )

    private val TELEGRAM_PREFIXES = listOf(
        "org.telegram.",
        "org.forkgram.",
        "com.exteragram.",
        "com.radolyn.ayugram",
        "uz.unnarsx.cherrygram",
        "app.nicegram",
        "ir.ilmili.telegraph",
    )

    private val VOICE_TITLE_TOKENS = setOf(
        "voice message",
        "voice note",
        "audio message",
        "audio note",
        "sprachnachricht",
        "sprachnotiz",
        "audio",
        "audiodatei",
        "video message",
        "round video",
        "videonachricht",
        "mensagem de voz",
        "message vocal",
        "nota de voz",
        "telegram",
        "telegram x",
        "nekogram",
        "ayugram",
        "exteragram",
    )

    private val TIMESTAMP_SUBTITLE_REGEX = Regex(
        pattern = "^(" +
            """\d{1,2}:\d{2}(\s?[ap]m)?""" +
            """|\d{1,2}[./-]\d{1,2}([./-]\d{2,4})?([,\s]+.*)?""" +
            """|(today|yesterday|heute|gestern)([,\s].*)?""" +
            """|(at|um)\s+\d{1,2}:\d{2}(\s?[ap]m)?""" +
            """|vor\s+\d+\s*(s|sek|min|m|std|h|tag|d)\b.*""" +
            """|\d+\s*(s|sec|min|m|h|hr|d)\s+ago""" +
            """|(jan|feb|mar|mär|apr|may|mai|jun|jul|aug|sep|oct|okt|nov|dec|dez)\w*\.?\s+\d{1,2}\b.*""" +
            """|\d{1,2}\.?\s+(jan|feb|mar|mär|apr|may|mai|jun|jul|aug|sep|oct|okt|nov|dec|dez)\w*\.?(\s+.*)?""" +
            ")$",
        option = RegexOption.IGNORE_CASE,
    )

    fun isWhatsAppPackage(packageName: String): Boolean {
        val pkg = packageName.trim().lowercase()
        return pkg in WHATSAPP_PACKAGES || pkg.startsWith("com.whatsapp.")
    }

    fun isTelegramPackage(packageName: String): Boolean {
        val pkg = packageName.trim().lowercase()
        return pkg in TELEGRAM_PACKAGES || TELEGRAM_PREFIXES.any { pkg.startsWith(it) }
    }

    fun isVoiceMessageMetadata(title: String, artist: String, album: String): Boolean {
        if (album.isNotBlank()) return false
        val t = title.trim().lowercase()
        val a = artist.trim().lowercase()
        if (t.isEmpty() || t in VOICE_TITLE_TOKENS) return true
        if (a.isEmpty() || a in VOICE_TITLE_TOKENS) return true
        return TIMESTAMP_SUBTITLE_REGEX.matches(a)
    }

    fun shouldExclude(
        packageName: String,
        title: String = "",
        artist: String = "",
        album: String = "",
    ): Boolean {
        if (packageName.isBlank()) return false
        if (isWhatsAppPackage(packageName)) return true
        if (isTelegramPackage(packageName)) {
            return isVoiceMessageMetadata(title = title, artist = artist, album = album)
        }
        return false
    }
}
