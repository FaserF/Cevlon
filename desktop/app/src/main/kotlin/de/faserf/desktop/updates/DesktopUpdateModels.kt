// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.updates

import de.faserf.updater.ChangelogParser
import de.faserf.updater.ChannelSelector
import de.faserf.updater.ReleaseInfo
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdatePolicyRules
import de.faserf.updater.VersionPrecedence

enum class DesktopUpdateChannel(val wire: String, val label: String) {
    STABLE("stable", "Stable"),
    BETA("beta", "Beta"),
    DEV("dev", "Dev");

    fun toShared(): UpdateChannel = when (this) {
        STABLE -> UpdateChannel.STABLE
        BETA -> UpdateChannel.BETA
        DEV -> UpdateChannel.DEV
    }

    companion object {
        fun fromShared(ch: UpdateChannel): DesktopUpdateChannel = when (ch) {
            UpdateChannel.STABLE -> STABLE
            UpdateChannel.BETA -> BETA
            UpdateChannel.DEV -> DEV
        }

        fun fromWire(value: String?): DesktopUpdateChannel =
            fromShared(UpdatePolicyRules.normalizeChannel(value))
    }
}

enum class DesktopAutoUpdatePolicy(val wire: String, val label: String, val description: String) {
    CHECK_NOTIFY("check_notify", "Check & Notify", "Check periodically and show a notification."),
    BACKGROUND_DOWNLOAD("background_download", "Background Download", "Download & verify in background, then prompt."),
    AUTO_INSTALL("auto_install", "Full Auto-Update", "Stage & silently install when idle or on exit.");

    companion object {
        fun fromWire(value: String?): DesktopAutoUpdatePolicy =
            entries.firstOrNull { it.wire.equals(value?.trim(), ignoreCase = true) } ?: CHECK_NOTIFY
    }
}

enum class DesktopUpdatePhase {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    AVAILABLE,
    DOWNLOADING,
    VERIFYING,
    READY,
    COUNTDOWN_INSTALL,
    INSTALLING,
    ERROR,
}

data class DesktopChangelogSection(
    val category: String,
    val items: List<String>,
)

data class DesktopReleaseNotesEntry(
    val tag: String,
    val version: String,
    val publishedAt: String,
    val sections: List<DesktopChangelogSection>,
    val rawMarkdown: String,
)

data class DesktopAvailableUpdate(
    val version: String,
    val tag: String,
    val publishedAt: String,
    val downloadUrl: String,
    val assetName: String,
    val sizeBytes: Long,
    val sha256: String?,
    val checksumsUrl: String?,
    val channel: DesktopUpdateChannel,
    val changelogMarkdown: String,
    val changelogEntries: List<DesktopReleaseNotesEntry>,
    val releaseUrl: String,
    val appcastItem: AppcastItem? = null,
)

data class DesktopUpdateState(
    val currentVersion: String = "0.5.0",
    val channel: DesktopUpdateChannel = DesktopUpdateChannel.STABLE,
    val checkIntervalHours: Int = UpdatePolicyRules.DEFAULT_INTERVAL_HOURS,
    val autoPolicy: DesktopAutoUpdatePolicy = DesktopAutoUpdatePolicy.CHECK_NOTIFY,
    val phase: DesktopUpdatePhase = DesktopUpdatePhase.IDLE,
    val available: DesktopAvailableUpdate? = null,
    val whatsNewRelease: DesktopReleaseNotesEntry? = null,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val countdownSeconds: Int = 0,
    val lastCheckedAtMs: Long = 0L,
    val pendingInstallOnExit: Boolean = false,
    val bannerDismissedForVersion: String? = null,
    val message: String? = null,
)

/**
 * Thin delegate to `FaserF/repo-template`'s shared pure-Kotlin updater core
 * (`VersionPrecedence`, `ChannelSelector`, `UpdatePolicyRules`, `ChangelogParser`).
 */
object DesktopUpdateLogic {
    val ALLOWED_INTERVAL_HOURS = UpdatePolicyRules.ALLOWED_INTERVAL_HOURS
    const val DEFAULT_INTERVAL_HOURS = UpdatePolicyRules.DEFAULT_INTERVAL_HOURS
    const val DEV_DEFAULT_INTERVAL_HOURS = UpdatePolicyRules.DEV_DEFAULT_INTERVAL_HOURS
    val SILENT_INSTALLER_ARGS = listOf("/VERYSILENT", "/SP-", "/CLOSEAPPLICATIONS", "/RESTARTAPPLICATIONS", "/NORESTART")

    fun effectiveIntervalForChannelChange(
        previous: DesktopUpdateChannel,
        next: DesktopUpdateChannel,
        currentIntervalHours: Int,
        explicitIntervalHours: Int? = null,
    ): Int = UpdatePolicyRules.effectiveIntervalForChannelChange(
        previous = previous.toShared(),
        next = next.toShared(),
        currentIntervalHours = currentIntervalHours,
        explicitIntervalHours = explicitIntervalHours,
    )

    fun isNewerVersion(candidate: String, current: String): Boolean =
        VersionPrecedence.isNewer(candidate, current)

    fun matchesChannel(tag: String, prerelease: Boolean, channel: DesktopUpdateChannel): Boolean =
        ChannelSelector.allows(
            channel.toShared(),
            ChannelSelector.classify(ReleaseInfo(tagName = tag, prerelease = prerelease)),
        )

    fun isSnoozed(snoozedUntilMs: Long, nowMs: Long): Boolean =
        UpdatePolicyRules.isSnoozed(snoozedUntilMs, nowMs)

    fun parseChangelogSections(markdown: String): List<DesktopChangelogSection> {
        val parsed = ChangelogParser.parseStructured(markdown)
        return parsed.sections.map { sec ->
            val label = sec.title?.takeIf { it.isNotBlank() } ?: sec.kind.name.lowercase().replaceFirstChar { it.uppercase() }
            DesktopChangelogSection(category = label, items = sec.items.map { it.text })
        }
    }
}
