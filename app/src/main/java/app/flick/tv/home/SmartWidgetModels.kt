// SPDX-License-Identifier: MIT
package app.flick.tv.home

import de.faserf.common.widgets.WidgetCategory
import de.faserf.common.widgets.WidgetSnapshotId
import de.faserf.common.widgets.WidgetSpanHint

internal enum class SmartWidgetId {
    AT_A_GLANCE,
    WEATHER,
    CALENDAR,
    HOME_CONTROLS,
    MEDIA_NOW_PLAYING,
    QUICK_ACTIONS,
    PRIVATE_DNS,
    TAILSCALE,
    DBF_DEPARTURES,
    FINANCE_HUB,
    OPENWRT,
    SHIELD_DNS,
    AEGIS_BOT,
    PAPERLESS_NGX,
    HERMES_AI,
    JELLYFIN_PICKS,
    LIVE_UPDATES,
    FLEET_STATUS,
    CUSTOM_METRIC;

    fun toSnapshotId(): WidgetSnapshotId = WidgetSnapshotId.valueOf(name)

    fun category(): WidgetCategory = when (this) {
        AT_A_GLANCE, WEATHER, CALENDAR, QUICK_ACTIONS -> WidgetCategory.ESSENTIALS
        HOME_CONTROLS, MEDIA_NOW_PLAYING, JELLYFIN_PICKS -> WidgetCategory.HOME_AND_MEDIA
        HERMES_AI, FLEET_STATUS, LIVE_UPDATES -> WidgetCategory.AI_AND_FLEET
        DBF_DEPARTURES, PRIVATE_DNS, TAILSCALE, OPENWRT -> WidgetCategory.COMMUTE_AND_NETWORK
        FINANCE_HUB, SHIELD_DNS, AEGIS_BOT, PAPERLESS_NGX, CUSTOM_METRIC -> WidgetCategory.INTEGRATIONS
    }

    fun defaultSpanHint(): WidgetSpanHint = when (this) {
        AT_A_GLANCE -> WidgetSpanHint.HERO
        WEATHER, HOME_CONTROLS, MEDIA_NOW_PLAYING, JELLYFIN_PICKS, DBF_DEPARTURES, HERMES_AI -> WidgetSpanHint.WIDE
        else -> WidgetSpanHint.COMPACT
    }

    /** Always-available local widgets (never collapsed into "Available to Connect"). */
    fun isAlwaysAvailable(): Boolean = when (this) {
        AT_A_GLANCE, WEATHER, CALENDAR, QUICK_ACTIONS, MEDIA_NOW_PLAYING, LIVE_UPDATES, PRIVATE_DNS, CUSTOM_METRIC -> true
        else -> false
    }

    companion object {
        fun fromSnapshotId(id: WidgetSnapshotId): SmartWidgetId = valueOf(id.name)
    }
}

internal enum class SmartWidgetSizeOverride {
    AUTO,
    COMPACT,
    WIDE,
}

internal data class SmartWidgetContext(
    val hourOfDay: Int,
    val hasActiveAlert: Boolean = false,
    val hasUpcomingEvent: Boolean = false,
    val isMediaPlaying: Boolean = false,
    val activeLightsCount: Int = 0,
    val unreadUpdatesCount: Int = 0,
)

internal data class SmartWidgetPrefs(
    val pinnedIds: Set<SmartWidgetId> = emptySet(),
    val hiddenIds: Set<SmartWidgetId> = emptySet(),
    val manualOrder: List<SmartWidgetId> = emptyList(),
    val sizeOverrides: Map<SmartWidgetId, SmartWidgetSizeOverride> = emptyMap(),
) {
    fun effectiveSpan(id: SmartWidgetId): WidgetSpanHint = when (sizeOverrides[id]) {
        SmartWidgetSizeOverride.WIDE -> if (id == SmartWidgetId.AT_A_GLANCE) WidgetSpanHint.HERO else WidgetSpanHint.WIDE
        SmartWidgetSizeOverride.COMPACT -> WidgetSpanHint.COMPACT
        SmartWidgetSizeOverride.AUTO, null -> id.defaultSpanHint()
    }
}

internal data class PartitionedSmartWidgets(
    val active: List<SmartWidgetId>,
    val unconfigured: List<SmartWidgetId>,
)

/**
 * Context-aware ranking engine for M3 Expressive Bento Smart Widgets:
 * - Honors hidden widgets and explicit user pinning/manual order first.
 * - Dynamically boosts alerts, live playback, upcoming events, commute windows, and evening lighting.
 */
internal fun rankSmartWidgets(
    ctx: SmartWidgetContext,
    prefs: SmartWidgetPrefs = SmartWidgetPrefs(),
): List<SmartWidgetId> {
    val visible = SmartWidgetId.entries.filter { it !in prefs.hiddenIds }
    if (visible.isEmpty()) return emptyList()

    val manualIndex = prefs.manualOrder.withIndex().associate { (i, id) -> id to i }
    return visible.sortedWith(
        compareByDescending<SmartWidgetId> { it in prefs.pinnedIds }
            .thenBy { manualIndex[it] ?: Int.MAX_VALUE }
            .thenByDescending { it == SmartWidgetId.AT_A_GLANCE }
            .thenByDescending { contextualPriorityScore(it, ctx) }
            .thenBy { it.ordinal },
    )
}

/**
 * Separates configured/active widgets from unconfigured integrations so the main deck
 * stays dense and live-first while unconfigured ones remain discoverable in a collapsible tray.
 */
internal fun partitionSmartWidgets(
    orderedIds: List<SmartWidgetId>,
    configuredIds: Set<SmartWidgetId>,
    pinnedIds: Set<SmartWidgetId> = emptySet(),
): PartitionedSmartWidgets {
    if (configuredIds.isEmpty()) {
        val active = orderedIds.filter { it.isAlwaysAvailable() || it in pinnedIds }
        val unconfigured = orderedIds.filterNot { it.isAlwaysAvailable() || it in pinnedIds }
        return PartitionedSmartWidgets(active, unconfigured)
    }
    val active = mutableListOf<SmartWidgetId>()
    val unconfigured = mutableListOf<SmartWidgetId>()
    for (id in orderedIds) {
        if (id.isAlwaysAvailable() || id in pinnedIds || id in configuredIds) active.add(id)
        else unconfigured.add(id)
    }
    return PartitionedSmartWidgets(active, unconfigured)
}

internal fun contextualPriorityScore(id: SmartWidgetId, ctx: SmartWidgetContext): Int = when (id) {
    SmartWidgetId.AT_A_GLANCE -> 100
    SmartWidgetId.HOME_CONTROLS -> when {
        ctx.hasActiveAlert -> 90
        ctx.hourOfDay in 18..23 || ctx.activeLightsCount > 0 -> 55
        else -> 35
    }
    SmartWidgetId.MEDIA_NOW_PLAYING -> if (ctx.isMediaPlaying) 85 else 30
    SmartWidgetId.CALENDAR -> when {
        ctx.hasUpcomingEvent -> 75
        ctx.hourOfDay in 6..11 -> 60
        else -> 25
    }
    SmartWidgetId.WEATHER -> if (ctx.hourOfDay in 6..18) 65 else 20
    SmartWidgetId.QUICK_ACTIONS -> 15
    SmartWidgetId.DBF_DEPARTURES -> if (ctx.hourOfDay in 6..9 || ctx.hourOfDay in 16..19) 78 else 32
    SmartWidgetId.PRIVATE_DNS -> 48
    SmartWidgetId.TAILSCALE -> 46
    SmartWidgetId.SHIELD_DNS -> 44
    SmartWidgetId.OPENWRT -> 38
    SmartWidgetId.AEGIS_BOT -> if (ctx.hasActiveAlert) 82 else 36
    SmartWidgetId.FINANCE_HUB -> if (ctx.hourOfDay in 18..22) 34 else 22
    SmartWidgetId.PAPERLESS_NGX -> 28
    SmartWidgetId.HERMES_AI -> 52
    SmartWidgetId.JELLYFIN_PICKS -> if (ctx.hourOfDay in 19..23) 68 else 30
    SmartWidgetId.LIVE_UPDATES -> when {
        ctx.hasActiveAlert -> 84
        ctx.unreadUpdatesCount > 0 -> 66
        else -> 58
    }
    SmartWidgetId.FLEET_STATUS -> 40
    SmartWidgetId.CUSTOM_METRIC -> 45
}

internal fun greetingResKey(hourOfDay: Int): String = when (hourOfDay.mod(24)) {
    in 5..11 -> "morning"
    in 12..17 -> "afternoon"
    in 18..22 -> "evening"
    else -> "night"
}
