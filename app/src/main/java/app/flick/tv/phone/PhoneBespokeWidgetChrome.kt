// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.home.WidgetDataRepository
import app.flick.tv.weather.WeatherReading
import de.faserf.common.widgets.GlobalWidgetThemeConfig
import de.faserf.common.widgets.GlobalWidgetThemePreset
import de.faserf.common.widgets.WidgetDomainArchetype
import de.faserf.common.widgets.WidgetHealth
import de.faserf.common.widgets.WidgetTileConfigCodec

/**
 * Maps each Cevlon widget ID to its bespoke [WidgetDomainArchetype] and directional
 * atmospheric gradient brush (ADR-010 compliant: zero central radial glow blobs).
 */
internal object PhoneBespokeWidgetChrome {
    fun archetypeFor(widgetId: String): WidgetDomainArchetype = when (widgetId.uppercase()) {
        "AT_A_GLANCE" -> WidgetDomainArchetype.HERO_AMBIENT
        "WEATHER", "WEATHER_TRANSIT" -> WidgetDomainArchetype.WEATHER_ATMOSPHERE
        "DBF_DEPARTURES" -> WidgetDomainArchetype.TRANSIT_BOARD
        "MEDIA_NOW_PLAYING", "JELLYFIN_PICKS" -> WidgetDomainArchetype.MEDIA_ARTWORK
        "HOME_CONTROLS" -> WidgetDomainArchetype.SMART_HOME_MATRIX
        "HERMES_AI" -> WidgetDomainArchetype.AI_PROMPT
        "CALENDAR", "DOCS_FINANCE", "PAPERLESS_NGX", "FINANCE_HUB" -> WidgetDomainArchetype.CALENDAR_EDITORIAL
        "LIVE_UPDATES" -> WidgetDomainArchetype.QUIET_STRIP
        else -> WidgetDomainArchetype.INFRA_TELEMETRY
    }

    fun weatherSkyBrush(weather: WeatherReading?, isDark: Boolean): Brush {
        val code = weather?.code ?: -1
        val isDay = weather?.isDay ?: true
        val (top, bottom) = when {
            code >= 95 -> Color(0xFF334155) to Color(0xFF0F172A) // Storm
            code >= 61 -> Color(0xFF1E3A5F) to Color(0xFF0B192C) // Rain
            code in 71..86 -> Color(0xFF475569) to Color(0xFF1E293B) // Snow
            code >= 45 -> Color(0xFF3F4E62) to Color(0xFF1A2230) // Fog
            code == 3 -> Color(0xFF334155) to Color(0xFF131B26) // Overcast
            isDay && code in 0..2 -> {
                if (isDark) Color(0xFF1D4ED8) to Color(0xFF0F172A)
                else Color(0xFF38BDF8) to Color(0xFF0284C7)
            }
            !isDay -> Color(0xFF1E1B4B) to Color(0xFF0B1020) // Clear night
            else -> Color(0xFF1E3A5F) to Color(0xFF0F172A)
        }
        return Brush.linearGradient(
            listOf(
                top.copy(alpha = if (isDark) 0.90f else 0.85f),
                bottom.copy(alpha = if (isDark) 0.92f else 0.88f),
            ),
        )
    }

    fun weatherTint(weather: WeatherReading?): Color = when {
        weather == null -> Color(0xFF38BDF8)
        weather.code >= 61 -> Color(0xFF38BDF8)
        weather.isDay && weather.code <= 2 -> Color(0xFFF59E0B)
        else -> Color(0xFF818CF8)
    }

    fun infraBrush(health: WidgetHealth?, cs: ColorScheme, isDark: Boolean): Brush {
        val accent = when (health) {
            WidgetHealth.OK -> Color(0xFF10B981)
            WidgetHealth.WARN -> Color(0xFFF59E0B)
            WidgetHealth.ERROR, WidgetHealth.OFFLINE -> Color(0xFFEF4444)
            else -> cs.primary
        }
        return Brush.verticalGradient(
            listOf(
                accent.copy(alpha = if (isDark) 0.14f else 0.10f),
                cs.surfaceContainer.copy(alpha = if (isDark) 0.82f else 0.90f),
            ),
        )
    }

    fun transitLineColor(train: String): Color {
        val t = train.trim().uppercase()
        return when {
            t.startsWith("S1") || t.startsWith("S2") || t.startsWith("S3") || t.startsWith("S4") ||
                t.startsWith("S5") || t.startsWith("S6") || t.startsWith("S7") || t.startsWith("S8") -> Color(0xFF10B981)
            t.startsWith("ICE") || t.startsWith("IC") -> Color(0xFFEF4444)
            t.startsWith("RE") || t.startsWith("RB") -> Color(0xFF3B82F6)
            t.startsWith("U") -> Color(0xFF0EA5E9)
            t.startsWith("BUS") || t.startsWith("M") -> Color(0xFFA855F7)
            else -> Color(0xFF38BDF8)
        }
    }
}

/** Resolves global widget theme defaulting empty configs to [GlobalWidgetThemePreset.DOMAIN_BESPOKE]. */
@Composable
internal fun rememberDefaultedGlobalWidgetTheme(json: String): GlobalWidgetThemeConfig =
    remember(json) {
        if (json.isBlank() || json == "{}") {
            GlobalWidgetThemeConfig.forPreset(GlobalWidgetThemePreset.DOMAIN_BESPOKE)
        } else {
            WidgetTileConfigCodec.decodeGlobalTheme(json)
        }
    }

/** Triggers the backed-up one-time v2 workspace auto-consolidation & unconfigured-widget prune. */
@Composable
internal fun AutoConsolidateWorkspaceV2Effect(
    workspaceStore: PhoneWorkspaceStore,
    workspace: PhoneWorkspaceState,
    cols: Int,
    rows: Int,
    showTopSmartSpace: Boolean,
    miniPlayerActive: Boolean,
) {
    val board by WidgetDataRepository.state.collectAsStateWithLifecycle()
    LaunchedEffect(board.hasLoadedOnce, workspace.layoutSchemaVersion, cols, rows, showTopSmartSpace) {
        if (board.hasLoadedOnce && workspace.layoutSchemaVersion < PhoneWorkspaceWidgetOps.LAYOUT_SCHEMA_V2) {
            val unconfigured = board.snapshots
                .filterValues { it.health == WidgetHealth.UNCONFIGURED }
                .keys.map { it.name }.toSet()
            workspaceStore.backupPreV2IfMissing()
            workspaceStore.update { cur ->
                PhoneWorkspaceWidgetOps.autoConsolidateAndPruneV2(
                    state = cur, cols = cols, rows = rows,
                    unconfiguredWidgetIds = unconfigured,
                    showTopSmartSpace = showTopSmartSpace,
                    miniPlayerActive = miniPlayerActive,
                )
            }
        }
    }
}
