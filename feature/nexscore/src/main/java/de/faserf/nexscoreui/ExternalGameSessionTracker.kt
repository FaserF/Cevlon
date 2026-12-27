// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import android.content.Context
import android.content.Intent
import de.faserf.nexscore.gamification.EcosystemCareerBridge
import de.faserf.nexscore.gamification.EcosystemXpDomain
import de.faserf.nexscore.gamification.PlayerGamificationProfile
import java.time.LocalDate

/**
 * Hybrid installed-Android-game session tracker:
 * Records launch timestamp when opening any external CATEGORY_GAME app from NexScore,
 * calculates foreground session duration on return (anti-AFK capped via [EcosystemCareerBridge]),
 * and awards Ecosystem Career XP without requiring privileged UsageStats permission.
 */
object ExternalGameSessionTracker {
    private const val PREFS_NAME = "nexscore_external_game_tracker"
    private const val KEY_ACTIVE_PKG = "active_pkg"
    private const val KEY_STARTED_AT_MS = "started_at_ms"

    fun launchAndTrack(context: Context, packageName: String): Boolean {
        val intent = context.packageManager.getLeanbackLaunchIntentForPackage(packageName)
            ?: context.packageManager.getLaunchIntentForPackage(packageName)
            ?: return false
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_ACTIVE_PKG, packageName)
            .putLong(KEY_STARTED_AT_MS, System.currentTimeMillis())
            .apply()
        return runCatching {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    fun consumePendingSession(context: Context, nowMs: Long = System.currentTimeMillis()): Pair<String, Int>? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pkg = prefs.getString(KEY_ACTIVE_PKG, null)?.takeIf { it.isNotBlank() } ?: return null
        val startMs = prefs.getLong(KEY_STARTED_AT_MS, 0L)
        prefs.edit().remove(KEY_ACTIVE_PKG).remove(KEY_STARTED_AT_MS).apply()
        if (startMs <= 0L || nowMs <= startMs) return null
        val minutes = ((nowMs - startMs) / 60_000L).toInt().coerceIn(0, EcosystemCareerBridge.MAX_PLAYTIME_MINUTES_PER_DAY)
        return if (minutes >= 2) pkg to minutes else null
    }

    fun creditReturnedSession(
        context: Context,
        profile: PlayerGamificationProfile,
        dateKey: String = LocalDate.now().toString(),
    ) = consumePendingSession(context)?.let { (pkg, minutes) ->
        EcosystemCareerBridge.awardEvent(
            profile = profile,
            domain = EcosystemXpDomain.EXTERNAL_GAME_PLAYTIME,
            dateKey = dateKey,
            eventId = "ext_${pkg}_${dateKey}_$minutes",
            amount = minutes,
        )
    }
}
