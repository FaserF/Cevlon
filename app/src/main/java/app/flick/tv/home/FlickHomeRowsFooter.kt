// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import android.content.Context
import androidx.compose.foundation.lazy.LazyListScope
import de.faserf.common.TvHomeChannelConfig
import de.faserf.common.TvHomeChannelsCodec

private const val TV_CHANNELS_MIGRATION_PREFS = "tv_home_channels_migration_v1"
private const val KEY_THIRD_PARTY_PREVIEWS_DISABLED_V1 = "third_party_previews_disabled_v1"

/**
 * One-time migration that disables non-launcher Android TV preview channels on existing installs
 * while keeping launcher-owned preview channels, built-ins, custom apps, and plugin shelves visible.
 */
internal fun migrateThirdPartyPreviewChannelsOnce(
    context: Context,
    effectiveChannels: List<TvHomeChannelConfig>,
    persistChannels: (List<TvHomeChannelConfig>) -> Unit,
) {
    val prefs = context.getSharedPreferences(TV_CHANNELS_MIGRATION_PREFS, Context.MODE_PRIVATE)
    if (prefs.getBoolean(KEY_THIRD_PARTY_PREVIEWS_DISABLED_V1, false)) return
    val cleaned = TvHomeChannelsCodec.disableThirdPartyPreviewChannels(effectiveChannels, context.packageName)
    if (cleaned != effectiveChannels) persistChannels(cleaned)
    prefs.edit().putBoolean(KEY_THIRD_PARTY_PREVIEWS_DISABLED_V1, true).apply()
}

internal fun LazyListScope.flickHomePluginShelfItem(
    ch: TvHomeChannelConfig,
    ctx: FlickHomeRowContext,
    rowKey: String,
    rowVPad: androidx.compose.ui.unit.Dp,
    headerSizeSp: Float,
    mediaWidth: androidx.compose.ui.unit.Dp,
    showGutter: Boolean,
    wrapChannel: @androidx.compose.runtime.Composable (String, @androidx.compose.runtime.Composable (androidx.compose.ui.unit.Dp) -> Unit) -> Unit,
    rememberRowActive: @androidx.compose.runtime.Composable () -> Boolean,
) {
    val shelf = ctx.pluginShelves.firstOrNull { it.id == ch.pluginShelfId } ?: return
    if (ctx.child || shelf.items.isEmpty()) return
    val itemKey = "plugin-shelf-${shelf.id}"
    item(key = itemKey, contentType = "plugin_shelf_row") {
        val scroll = rememberChannelScrollState()
        val shown = androidx.compose.runtime.remember(shelf.items, ch.maxItems) { shelf.items.take(ch.maxItems) }
        wrapChannel(itemKey) { startPad ->
            val isRowActive = rememberRowActive()
            val rowStyle = computeEffectiveRowAlpha(rowKey, isRowActive, ctx.isIdle, ctx.state.settings.compactTiles, ctx.fontScale)
            PluginShelfChannelRowBody(
                channel = ch, shelf = shelf, items = shown, scrollState = scroll, startPad = startPad, rowVPad = rowVPad,
                headerSizeSp = headerSizeSp, headerWeight = if (isRowActive && !ctx.isIdle) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Medium,
                headerAlpha = rowStyle.headerAlpha, mediaWidth = mediaWidth, focusedScale = rowStyle.cardFocusedScale, showGutter = showGutter, ctx = ctx,
            )
        }
    }
}

internal fun LazyListScope.flickHomePluginAndFooterItems(ctx: FlickHomeRowContext) {
    val showGutter = !ctx.child
    item(key = "customize-channels-footer", contentType = "footer") {
        CustomizeChannelsFooterButton(
            enabled = ctx.backgroundEnabled,
            modifier = ctx.homeFocus("customize-channels", !showGutter, true, "customize_channels", 0),
            onClick = { ctx.onOpenChannelManager(null) },
        )
    }
}
