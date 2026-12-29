// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * CI guard preventing unfocusable `.clickable(...)` / `.combinedClickable(...)` regressions
 * across critical TV-reachable screens.
 *
 * Touch-only full-screen backdrop scrims must be annotated with `// tv-touch-backdrop`.
 */
class TvDpadFocusAuditTest {
    private val auditedFiles = listOf(
        "app/src/main/java/app/flick/tv/home/TvChannelRowShell.kt",
        "app/src/main/java/app/flick/tv/home/WidgetManagerSheet.kt",
        "app/src/main/java/app/flick/tv/home/HeroCarouselChrome.kt",
        "app/src/main/java/app/flick/tv/settings/DeepLinkedSettingsCards.kt",
        "app/src/main/java/app/flick/tv/notifications/AiNotificationHubComponents.kt",
        "app/src/main/java/app/flick/tv/notifications/AiDigestSummaryPill.kt",
        "app/src/main/java/app/flick/tv/automation/RoutineStudioScreen.kt",
        "app/src/main/java/app/flick/tv/PluginShelvesSection.kt",
        "app/src/main/java/app/flick/tv/FaserfFloatingRemoteOverlay.kt",
        "feature/cinema/src/main/java/de/faserf/cinema/ui/LiveTvEpgTab.kt",
        "feature/cinema/src/main/java/de/faserf/cinema/player/TvCinemaSideDrawer.kt",
        "feature/media-hub-ecosystem/src/main/java/de/faserf/mediahub/tv/TvAudioLabParityRow.kt",
        "feature/media-hub-ecosystem/src/main/java/de/faserf/mediahub/tv/MusicTvMiniPlayerPill.kt",
        "feature/media-hub-ecosystem/src/main/java/de/faserf/mediahub/tv/TvNowPlayingScreen.kt",
        "feature/video-hub/src/main/java/de/faserf/videohub/ui/VideoHubComponents.kt",
    )

    private val focusSignals = listOf(
        ".focusable(",
        ".faserfFocus(",
        ".faserfTvClickable(",
        "tv-touch-backdrop",
        "onFocusChanged",
    )

    @Test
    fun tvClickableControlsRemainDpadFocusable() {
        val repoRoot = generateSequence(File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").exists() }
            ?: File(".")

        val violations = mutableListOf<String>()
        for (rel in auditedFiles) {
            val file = File(repoRoot, rel)
            if (!file.exists()) continue
            val lines = file.readLines(Charsets.UTF_8)
            lines.forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                if (".clickable(" in trimmed || ".combinedClickable(" in trimmed) {
                    val windowStart = (idx - 8).coerceAtLeast(0)
                    val windowEnd = (idx + 2).coerceAtMost(lines.lastIndex)
                    val window = lines.subList(windowStart, windowEnd + 1).joinToString("\n")
                    val hasSignal = focusSignals.any { it in window } ||
                        "onClick = onDismiss" in trimmed && "scrim" in window.lowercase()
                    if (!hasSignal) {
                        violations.add("$rel:${idx + 1}: $trimmed")
                    }
                }
            }
        }
        assertTrue(
            "Found TV .clickable() calls missing D-Pad focusability signal:\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun flickScreenRespectsGutterFocusBeforeRowJump() {
        val repoRoot = generateSequence(File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").exists() }
            ?: File(".")
        val flickScreen = File(repoRoot, "app/src/main/java/app/flick/tv/home/FlickScreen.kt")
        assertTrue(flickScreen.exists())
        val content = flickScreen.readText(Charsets.UTF_8)
        assertTrue(
            "FlickScreen must pass suppressVerticalRowJump = gutterFocused || reorderingChannelId != null",
            "suppressVerticalRowJump = gutterFocused || reorderingChannelId != null" in content,
        )
    }
}
