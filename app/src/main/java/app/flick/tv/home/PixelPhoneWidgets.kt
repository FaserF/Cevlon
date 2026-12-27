// SPDX-License-Identifier: MIT
package app.flick.tv.home

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.flick.tv.weather.WeatherReading
import de.faserf.common.SmartFeedCard

/**
 * Unified Smart Widgets page for Pixel / Smartphone mode.
 * Shares the live M3 Expressive Bento grid and [WidgetDataRepository] with Android TV.
 */
@Composable
fun PixelPhoneWidgetsPage(
    cards: List<SmartFeedCard> = emptyList(),
    weather: WeatherReading? = null,
    onOpenHa: () -> Unit = {},
    onOpenMedia: () -> Unit = {},
    onOpenRemote: () -> Unit = {},
    onSnoozeAlert: (String) -> Unit = {},
    onOpenHermes: () -> Unit = onOpenHa,
    onPrevMedia: () -> Unit = onOpenMedia,
    onToggleMedia: () -> Unit = onOpenMedia,
    onNextMedia: () -> Unit = onOpenMedia,
    modifier: Modifier = Modifier,
) {
    UniversalWidgetsGrid(
        cards = cards,
        isPhone = true,
        onOpenHa = onOpenHa,
        onOpenMedia = onOpenMedia,
        onOpenRemote = onOpenRemote,
        onSnoozeAlert = onSnoozeAlert,
        onOpenHermes = onOpenHermes,
        onPrevMedia = onPrevMedia,
        onToggleMedia = onToggleMedia,
        onNextMedia = onNextMedia,
        weather = weather,
        modifier = modifier.fillMaxSize(),
    )
}
