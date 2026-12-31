// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import de.faserf.common.widgets.WidgetStackConfig
import de.faserf.common.widgets.WidgetStackEntry
import de.faserf.common.widgets.WidgetTileConfig
import de.faserf.common.widgets.WidgetTileConfigCodec
import java.util.UUID

/**
 * Widget configuration, stack merging, swipe-shortcut binding, and non-destructive
 * At-a-Glance migration operations separated cleanly from [PhoneWorkspaceOps].
 */
object PhoneWorkspaceWidgetOps {
    fun updateSmartWidgetConfig(
        state: PhoneWorkspaceState,
        itemId: String,
        titleOverride: String,
        configJson: String,
    ): PhoneWorkspaceState = state.copy(
        items = state.items.map { item ->
            if (item.id == itemId && item is PhoneGridItem.SmartWidgetTile) {
                item.copy(titleOverride = titleOverride, configJson = configJson)
            } else item
        },
    ).normalized()

    fun mergeIntoWidgetStack(
        state: PhoneWorkspaceState,
        targetId: String,
        sourceId: String,
    ): PhoneWorkspaceState {
        if (targetId == sourceId) return state
        val target = state.items.firstOrNull { it.id == targetId } as? PhoneGridItem.SmartWidgetTile ?: return state
        val source = state.items.firstOrNull { it.id == sourceId } as? PhoneGridItem.SmartWidgetTile ?: return state

        val tCfg = WidgetTileConfigCodec.decode(target.configJson)
        val sCfg = WidgetTileConfigCodec.decode(source.configJson)
        val baseEntries = tCfg.stack.entries.ifEmpty {
            listOf(WidgetStackEntry(target.widgetId, target.titleOverride, tCfg.data))
        }
        val sourceEntries = sCfg.stack.entries.ifEmpty {
            listOf(WidgetStackEntry(source.widgetId, source.titleOverride, sCfg.data))
        }
        val merged = (baseEntries + sourceEntries).distinctBy { "${it.widgetId}:${it.titleOverride}:${it.dataBinding.weatherLocationName}:${it.dataBinding.transitStation}" }.take(5)
        val nextCfg = tCfg.copy(stack = WidgetStackConfig(entries = merged, smartRotate = tCfg.stack.smartRotate, activeIndex = 0))
        val updatedTarget = target.copy(configJson = WidgetTileConfigCodec.encode(nextCfg))
        return state.copy(
            items = state.items.filterNot { it.id == sourceId }.map { if (it.id == targetId) updatedTarget else it },
        ).normalized()
    }

    fun setAppSwipeShortcut(
        state: PhoneWorkspaceState,
        itemId: String,
        shortcutId: String?,
    ): PhoneWorkspaceState = state.copy(
        items = state.items.map { item ->
            if (item.id == itemId && item is PhoneGridItem.AppTile) {
                item.copy(swipeShortcutId = shortcutId?.takeIf { it.isNotBlank() })
            } else item
        },
    ).normalized()

    fun toggleFolderSwipeFirstApp(
        state: PhoneWorkspaceState,
        folderId: String,
        enabled: Boolean,
    ): PhoneWorkspaceState = state.copy(
        items = state.items.map { item ->
            if (item.id == folderId && item is PhoneGridItem.FolderTile) item.copy(swipeFirstApp = enabled) else item
        },
        dock = state.dock.map { slot ->
            if (slot is PhoneDockItem.Folder && slot.id == folderId) slot.copy(swipeFirstApp = enabled) else slot
        },
    ).normalized()

    fun updateFolderTitle(
        state: PhoneWorkspaceState,
        folderId: String,
        title: String,
    ): PhoneWorkspaceState = state.copy(
        items = state.items.map { item ->
            if (item.id == folderId && item is PhoneGridItem.FolderTile) item.copy(title = title) else item
        },
        dock = state.dock.map { slot ->
            if (slot is PhoneDockItem.Folder && slot.id == folderId) slot.copy(title = title) else slot
        },
    ).normalized()

    /**
     * Non-destructively removes duplicate `AT_A_GLANCE` grid tiles only when the fixed
     * top SmartSpace header is enabled (Android 17/18 dedupe).
     */
    fun dedupeRedundantAtAGlance(
        state: PhoneWorkspaceState,
        showTopSmartSpace: Boolean,
    ): PhoneWorkspaceState {
        if (!showTopSmartSpace) return state
        val filtered = state.items.filterNot {
            it is PhoneGridItem.SmartWidgetTile && it.widgetId.equals("AT_A_GLANCE", ignoreCase = true)
        }
        return if (filtered.size == state.items.size) state else state.copy(items = filtered).normalized()
    }

    /** Inserts a resizable `AT_A_GLANCE` grid tile on page 0 (or first free slot) when turning off top header. */
    fun addAtAGlanceToGrid(
        state: PhoneWorkspaceState,
        cols: Int,
        rows: Int,
    ): PhoneWorkspaceState {
        val alreadyPresent = state.items.any {
            it is PhoneGridItem.SmartWidgetTile && it.widgetId.equals("AT_A_GLANCE", ignoreCase = true)
        }
        if (alreadyPresent) return state
        val spanX = cols.coerceIn(2, 4)
        val (page, x, y) = PhoneWorkspaceOps.findFirstFreeSlot(state, spanX, 1, cols, rows, preferredPage = 0)
        val tile = PhoneGridItem.SmartWidgetTile(
            id = "sw_aag_${UUID.randomUUID().toString().take(8)}",
            widgetId = "AT_A_GLANCE",
            titleOverride = "",
            configJson = WidgetTileConfigCodec.encode(WidgetTileConfig()),
            page = page,
            cellX = x,
            cellY = y,
            spanX = spanX,
            spanY = 1,
        )
        return state.copy(pageCount = maxOf(state.pageCount, page + 1), items = state.items + tile).normalized()
    }

    private val COMPACT_HEIGHT_WIDGET_IDS = setOf(
        "AT_A_GLANCE",
        "CALENDAR",
        "LIVE_UPDATES",
        "FLEET_STATUS",
        "MEDIA_NOW_PLAYING",
    )

    /**
     * Non-destructively compacts oversized ambient/single-line smart widgets (`spanY > 1`)
     * down to `spanY = 1` while leaving all icons, folders, and positions untouched.
     */
    fun optimizeCompactWidgetSpans(state: PhoneWorkspaceState): PhoneWorkspaceState {
        var changed = false
        val updated = state.items.map { item ->
            if (item is PhoneGridItem.SmartWidgetTile &&
                item.spanY > 1 &&
                item.widgetId.uppercase() in COMPACT_HEIGHT_WIDGET_IDS
            ) {
                changed = true
                item.copy(spanY = 1)
            } else {
                item
            }
        }
        return if (changed) state.copy(items = updated).normalized() else state
    }

    private val INFRA_MERGE_IDS = setOf("SHIELD_DNS", "PRIVATE_DNS", "OPENWRT", "FLEET_STATUS")
    private val DOCS_MERGE_IDS = setOf("CALENDAR", "PAPERLESS_NGX", "FINANCE_HUB")

    /**
     * Non-destructively consolidates redundant pairs/triples on Home pages into denser unified
     * Liquid Glass cards (`WEATHER_TRANSIT`, `INFRA_STATUS`, `DOCS_FINANCE`), and drops
     * `MEDIA_NOW_PLAYING` when the dock Mini Media Player is active.
     * Individual widgets remain selectable anytime in the Widget Picker.
     */
    fun consolidateRedundantWidgets(
        state: PhoneWorkspaceState,
        cols: Int,
        miniPlayerActive: Boolean = false,
    ): PhoneWorkspaceState {
        val items = state.items.toMutableList()
        var changed = false

        if (miniPlayerActive) {
            val removed = items.removeAll {
                it is PhoneGridItem.SmartWidgetTile && it.widgetId.equals("MEDIA_NOW_PLAYING", ignoreCase = true)
            }
            if (removed) changed = true
        }

        fun mergeGroup(targetId: String, sourceIds: Set<String>, minCount: Int = 2) {
            if (items.any { it is PhoneGridItem.SmartWidgetTile && it.widgetId.equals(targetId, true) }) return
            val matches = items.filter {
                it is PhoneGridItem.SmartWidgetTile && it.widgetId.uppercase() in sourceIds
            }.map { it as PhoneGridItem.SmartWidgetTile }
            if (matches.size < minCount) return
            val anchor = matches.minWith(compareBy<PhoneGridItem.SmartWidgetTile> { it.page }.thenBy { it.cellY }.thenBy { it.cellX })
            val dropIds = matches.map { it.id }.toSet()
            items.removeAll { it.id in dropIds }
            items.add(
                anchor.copy(
                    widgetId = targetId,
                    titleOverride = "",
                    cellX = 0,
                    spanX = cols.coerceIn(2, 4),
                    spanY = 1,
                ),
            )
            changed = true
        }

        mergeGroup("WEATHER_TRANSIT", setOf("WEATHER", "DBF_DEPARTURES"), minCount = 2)
        mergeGroup("INFRA_STATUS", INFRA_MERGE_IDS, minCount = 2)
        mergeGroup("DOCS_FINANCE", DOCS_MERGE_IDS, minCount = 2)

        return if (changed) state.copy(items = items).normalized() else state
    }

    const val LAYOUT_SCHEMA_V2 = 2

    /**
     * One-time v2 auto-consolidation migration:
     * 1. Dedupes redundant `AT_A_GLANCE` when top SmartSpace header is active.
     * 2. Shrinks oversized ambient widgets to `spanY = 1`.
     * 3. Merges legacy pairs/triples (`WEATHER_TRANSIT`, `INFRA_STATUS`, `DOCS_FINANCE`).
     * 4. Prunes `SmartWidgetTile`s whose integration is explicitly unconfigured (never touches apps/folders/OS widgets).
     * 5. Bumps [PhoneWorkspaceState.layoutSchemaVersion] to [LAYOUT_SCHEMA_V2] so it runs exactly once.
     */
    fun autoConsolidateAndPruneV2(
        state: PhoneWorkspaceState,
        cols: Int,
        rows: Int,
        unconfiguredWidgetIds: Set<String>,
        showTopSmartSpace: Boolean,
        miniPlayerActive: Boolean = false,
    ): PhoneWorkspaceState {
        if (state.layoutSchemaVersion >= LAYOUT_SCHEMA_V2) return state
        val upperUnconfigured = unconfiguredWidgetIds.map { it.uppercase() }.toSet()
        var next = dedupeRedundantAtAGlance(state, showTopSmartSpace)
        next = optimizeCompactWidgetSpans(next)
        next = consolidateRedundantWidgets(next, cols, miniPlayerActive = miniPlayerActive)
        if (upperUnconfigured.isNotEmpty()) {
            val pruned = next.items.filterNot { item ->
                item is PhoneGridItem.SmartWidgetTile && item.widgetId.uppercase() in upperUnconfigured
            }
            if (pruned.size != next.items.size) {
                next = next.copy(items = pruned)
            }
        }
        for (p in 0 until next.pageCount) {
            next = PhoneWorkspaceOps.compactPage(next, p, cols, rows)
        }
        return next.copy(layoutSchemaVersion = LAYOUT_SCHEMA_V2).normalized()
    }
}
