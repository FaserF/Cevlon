// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

/**
 * Pure JVM filter suppressing background sync, status-check, and ephemeral typing noise
 * before notifications enter the encrypted digest ring buffer or unread counter.
 */
object NotificationNoiseFilter {
    private val NOISE_SUBSTRINGS = listOf(
        "checking for messages",
        "checking for new messages",
        "checking messages",
        "nachrichten werden abgerufen",
        "suche nach nachrichten",
        "suche nach neuen nachrichten",
        "waiting for network",
        "warte auf netzwerk",
        "waiting for wi-fi",
        "waiting for wifi",
        "warte auf wlan",
        "connecting...",
        "connecting…",
        "verbinde...",
        "verbinde…",
        "reconnecting",
        "synchronizing",
        "synchronisiere",
        "syncing messages",
        "background service",
        "hintergrunddienst",
        "backup in progress",
        "sicherung läuft",
        "restoring messages",
        "downloading language",
        "is typing",
        "tippt gerade",
        "schreibt...",
        "schreibt…",
    )

    private val NOISE_CHANNEL_TOKENS = listOf(
        "checking",
        "background_sync",
        "silent_background",
        "sync_status",
        "foreground_service",
        "backup",
        "typing",
    )

    private val EXACT_NOISE_BODIES = setOf(
        "checking",
        "syncing",
        "updating",
        "connected",
        "disconnected",
        "typing...",
        "typing…",
        "active",
        "running",
    )

    /** Returns `true` when the notification is transient background/sync noise that adds zero value. */
    fun isBackgroundNoise(
        packageName: String,
        appLabel: String,
        title: String,
        text: String,
        channelId: String = "",
        isOngoing: Boolean = false,
    ): Boolean {
        val cleanTitle = title.trim()
        val cleanText = text.trim()
        if (cleanTitle.isBlank() && cleanText.isBlank()) return true

        val lowerTitle = cleanTitle.lowercase()
        val lowerText = cleanText.lowercase()
        val lowerChannel = channelId.trim().lowercase()
        val combined = "$lowerTitle $lowerText"

        // Duplicate echo where both title and text are just the app name (common sync stubs).
        val lowerApp = appLabel.trim().lowercase()
        if (lowerApp.isNotBlank() &&
            (lowerTitle == lowerApp || lowerTitle.isBlank()) &&
            (lowerText == lowerApp || lowerText.isBlank())
        ) {
            return true
        }

        if (lowerText in EXACT_NOISE_BODIES && (isOngoing || lowerTitle == lowerApp || lowerTitle.isBlank())) {
            return true
        }

        if (NOISE_SUBSTRINGS.any { combined.contains(it) }) {
            return true
        }

        if (lowerChannel.isNotBlank() && NOISE_CHANNEL_TOKENS.any { lowerChannel.contains(it) }) {
            if (isOngoing || lowerText.length < 48 || combined.contains("signal") || combined.contains("whatsapp")) {
                return true
            }
        }

        // Ongoing messenger sync stubs (Signal/WhatsApp/Telegram "running in background").
        val pkg = packageName.trim().lowercase()
        if (isOngoing && (pkg == "org.thoughtcrime.securesms" || pkg.startsWith("com.whatsapp") || pkg.contains("telegram"))) {
            if (lowerText.contains("running") || lowerText.contains("wird ausgeführt") ||
                lowerText.contains("background") || lowerText.contains("hintergrund") ||
                lowerText.contains("service") || lowerText.contains("dienst")
            ) {
                return true
            }
        }

        return false
    }
}
