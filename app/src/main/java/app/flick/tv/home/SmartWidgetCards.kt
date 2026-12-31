// SPDX-License-Identifier: MIT
package app.flick.tv.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.flick.tv.R
import app.flick.tv.weather.WeatherReading
import app.flick.tv.weather.icon
import coil.compose.AsyncImage
import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SmartFeedCard
import de.faserf.designsystem.tokens.FaserfDarkColors

@Composable
internal fun AtAGlanceHeroWidget(
    greeting: String,
    dateLabel: String,
    weather: WeatherReading?,
    weatherCard: SmartFeedCard?,
    highlightCard: SmartFeedCard?,
    isPhone: Boolean,
    onClick: () -> Unit,
    customizeBar: (@Composable () -> Unit)?,
) {
    val accent = if (highlightCard?.id == "ha_alert") M3ExpressiveTokens.AccentDanger else M3ExpressiveTokens.AccentPrimary
    WidgetCardShell(accent = accent, isPhone = isPhone, isHero = true, archetype = de.faserf.common.widgets.WidgetDomainArchetype.HERO_AMBIENT, onClick = onClick, customizeBar = customizeBar) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                WidgetBadgePill(stringResource(R.string.widget_at_a_glance_badge), Icons.Rounded.AutoAwesome, accent, isPhone)
                Text(
                    text = greeting,
                    color = Color.White,
                    fontSize = if (isPhone) 24.sp else 30.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    text = dateLabel,
                    color = M3Theme.colorScheme.onSurfaceVariant,
                    fontSize = if (isPhone) 13.sp else 15.sp,
                    maxLines = 1,
                )
            }
            val tempText = weather?.let { "${it.temperature}°" }
                ?: weatherCard?.title?.substringBefore("•")?.trim()?.takeIf { it.isNotBlank() }
            if (tempText != null) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Icon(
                        imageVector = weather?.icon ?: Icons.Rounded.Cloud,
                        contentDescription = null,
                        tint = if (weather?.isDay == false) Color(0xFF93C5FD) else FaserfDarkColors.Warn,
                        modifier = Modifier.size(if (isPhone) 24.dp else 28.dp),
                    )
                    Text(
                        text = tempText,
                        color = Color.White,
                        fontSize = if (isPhone) 28.sp else 34.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    weather?.condition?.label?.let { cond ->
                        Text(cond, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = if (isPhone) 11.sp else 12.sp, maxLines = 1)
                    }
                }
            }
        }
        if (highlightCard != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(M3Theme.colorScheme.surfaceContainerLowest.copy(alpha = 0.42f))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WidgetStatusChip(highlightCard.badge, accent, showDot = true, isPhone = isPhone)
                Text(
                    text = highlightCard.title,
                    color = Color.White,
                    fontSize = if (isPhone) 12.5.sp else 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WeatherSmartWidget(
    weather: WeatherReading?,
    weatherCard: SmartFeedCard?,
    german: Boolean,
    isPhone: Boolean,
    onClick: () -> Unit,
    customizeBar: (@Composable () -> Unit)?,
) {
    val accent = M3ExpressiveTokens.AccentPrimary
    WidgetCardShell(accent = accent, isPhone = isPhone, archetype = de.faserf.common.widgets.WidgetDomainArchetype.WEATHER_ATMOSPHERE, onClick = onClick, customizeBar = customizeBar) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WidgetBadgePill(stringResource(R.string.widget_weather_badge), weather?.icon ?: Icons.Rounded.Cloud, accent, isPhone)
            if (weather?.highTemp != null && weather.lowTemp != null) {
                WidgetStatusChip("H ${weather.highTemp}° · L ${weather.lowTemp}°", accent, isPhone = isPhone)
            }
        }
        Text(
            text = weather?.let { "${it.temperature}° ${it.condition.label}" }
                ?: weatherCard?.title
                ?: stringResource(R.string.widget_weather_empty_title),
            color = Color.White,
            fontSize = if (isPhone) 22.sp else 26.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (weather != null) {
            val chips = buildList {
                weather.apparentTemp?.let { add(if (german) "Gefühlt ${it}°" else "Feels ${it}°") }
                weather.precipProbNextHour?.let { add(if (german) "Regen $it%" else "Rain $it%") }
                weather.windKmh?.let { add("$it km/h") }
                weather.uvIndex?.let { add("UV ${it.toInt()}") }
            }
            if (chips.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    chips.take(4).forEach { chip ->
                        Text(
                            text = chip,
                            color = Color.White.copy(alpha = 0.88f),
                            fontSize = if (isPhone) 11.sp else 12.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White.copy(alpha = 0.09f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
            if (weather.hourlySlots.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    weather.hourlySlots.take(if (isPhone) 4 else 5).forEach { slot ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.07f))
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(slot.hourLabel, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 10.sp, maxLines = 1)
                            Text("${slot.temperature}°", color = Color.White, fontSize = if (isPhone) 12.sp else 13.sp, fontWeight = FontWeight.SemiBold)
                            if (slot.precipProbPct > 0) {
                                Text("${slot.precipProbPct}%", color = accent, fontSize = 9.5.sp)
                            }
                        }
                    }
                }
            }
        } else {
            Text(
                weatherCard?.subtitle ?: stringResource(R.string.widget_weather_empty_subtitle),
                color = M3ExpressiveTokens.OnSurfaceMuted,
                fontSize = if (isPhone) 12.5.sp else 13.5.sp,
                maxLines = 2,
            )
        }
    }
}

@Composable
internal fun CalendarSmartWidget(
    calCard: SmartFeedCard?,
    isPhone: Boolean,
    onClick: () -> Unit,
    customizeBar: (@Composable () -> Unit)?,
) {
    val accent = M3Theme.colorScheme.tertiary
    WidgetCardShell(accent = accent, isPhone = isPhone, archetype = de.faserf.common.widgets.WidgetDomainArchetype.WEATHER_ATMOSPHERE, onClick = onClick, customizeBar = customizeBar) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WidgetBadgePill(stringResource(R.string.widget_calendar_badge), Icons.Rounded.CalendarMonth, accent, isPhone)
            if (calCard != null && calCard.liveEtaLabel.isNotBlank()) {
                WidgetStatusChip(calCard.liveEtaLabel, accent, showDot = true, isPhone = isPhone)
            }
        }
        Text(
            calCard?.title ?: stringResource(R.string.widget_calendar_empty_title),
            color = Color.White,
            fontSize = if (isPhone) 15.5.sp else 17.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            calCard?.subtitle ?: stringResource(R.string.widget_calendar_empty_subtitle),
            color = M3ExpressiveTokens.OnSurfaceMuted,
            fontSize = if (isPhone) 12.sp else 13.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun HomeControlsWidget(
    alertCard: SmartFeedCard?,
    lightsCard: SmartFeedCard?,
    isPhone: Boolean,
    onOpenHa: () -> Unit,
    onSnoozeAlert: (String) -> Unit,
    customizeBar: (@Composable () -> Unit)?,
) {
    val hasAlert = alertCard != null
    val accent = if (hasAlert) M3ExpressiveTokens.AccentDanger else FaserfDarkColors.Ok
    val badge = stringResource(if (hasAlert) R.string.widget_home_badge_alert else R.string.widget_home_badge_calm)
    val title = alertCard?.title ?: lightsCard?.title ?: stringResource(R.string.widget_home_calm_title)
    val subtitle = alertCard?.subtitle ?: lightsCard?.subtitle ?: stringResource(R.string.widget_home_calm_subtitle)

    WidgetCardShell(accent = accent, isPhone = isPhone, onClick = onOpenHa, customizeBar = customizeBar) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WidgetBadgePill(badge, if (hasAlert) Icons.Rounded.NotificationsActive else Icons.Rounded.Home, accent, isPhone)
            WidgetActionChip(
                label = stringResource(if (hasAlert) R.string.widget_home_snooze else R.string.widget_home_open),
                accent = accent,
                isPhone = isPhone,
                onClick = {
                    if (hasAlert && alertCard.target.isNotBlank()) onSnoozeAlert(alertCard.target)
                    else onOpenHa()
                },
            )
        }
        Text(title, color = Color.White, fontSize = if (isPhone) 15.5.sp else 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(subtitle, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = if (isPhone) 12.sp else 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun MediaSmartWidget(
    nowPlaying: DreamNowPlayingSnapshot?,
    mediaCard: SmartFeedCard?,
    isPhone: Boolean,
    onOpenMedia: () -> Unit,
    onPrevMedia: () -> Unit,
    onToggleMedia: () -> Unit,
    onNextMedia: () -> Unit,
    customizeBar: (@Composable () -> Unit)?,
) {
    val accent = M3ExpressiveTokens.AccentTertiary
    val title = nowPlaying?.title?.takeIf { it.isNotBlank() }
        ?: mediaCard?.title
        ?: stringResource(R.string.widget_media_idle_title)
    val subtitle = nowPlaying?.artist?.takeIf { it.isNotBlank() }
        ?: mediaCard?.subtitle
        ?: stringResource(R.string.widget_media_idle_subtitle)
    val isPlaying = nowPlaying?.isPlaying == true

    WidgetCardShell(accent = accent, isPhone = isPhone, onClick = onOpenMedia, customizeBar = customizeBar) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WidgetBadgePill(stringResource(R.string.widget_media_badge), Icons.Rounded.MusicNote, accent, isPhone)
            WidgetStatusChip(
                text = if (isPlaying) "LIVE" else stringResource(R.string.widget_media_open_hub),
                accent = accent,
                showDot = isPlaying,
                isPhone = isPhone,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(if (isPhone) 52.dp else 62.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center,
            ) {
                val art = nowPlaying?.artworkUrl.orEmpty()
                if (art.isNotBlank()) {
                    AsyncImage(model = art, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Icon(Icons.Rounded.MusicNote, null, tint = accent, modifier = Modifier.size(26.dp))
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, color = Color.White, fontSize = if (isPhone) 15.sp else 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = if (isPhone) 12.sp else 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (nowPlaying != null) {
            if (mediaCard?.liveProgressPercent != null) {
                WidgetMiniBar(mediaCard.liveProgressPercent ?: 0, accent)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WidgetActionChip(stringResource(R.string.widget_media_prev), accent, Icons.Rounded.SkipPrevious, isPhone, onPrevMedia)
                WidgetActionChip(
                    label = stringResource(R.string.widget_media_play_pause),
                    accent = accent,
                    icon = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    isPhone = isPhone,
                    onClick = onToggleMedia,
                )
                WidgetActionChip(stringResource(R.string.widget_media_next), accent, Icons.Rounded.SkipNext, isPhone, onNextMedia)
            }
        }
    }
}

@Composable
internal fun QuickActionsWidget(
    isPhone: Boolean,
    onOpenHa: () -> Unit,
    onOpenMedia: () -> Unit,
    onOpenRemote: () -> Unit,
    onOpenHermes: () -> Unit,
    customizeBar: (@Composable () -> Unit)?,
) {
    val accent = M3ExpressiveTokens.AccentSecondary
    WidgetCardShell(accent = accent, isPhone = isPhone, onClick = onOpenHa, customizeBar = customizeBar) {
        WidgetBadgePill(stringResource(R.string.widget_actions_badge), Icons.Rounded.AutoAwesome, accent, isPhone)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WidgetActionChip(stringResource(R.string.widget_action_lights), FaserfDarkColors.Warn, Icons.Rounded.Lightbulb, isPhone, onOpenHa)
            WidgetActionChip(stringResource(R.string.widget_action_media), M3ExpressiveTokens.AccentTertiary, Icons.Rounded.PlayArrow, isPhone, onOpenMedia)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WidgetActionChip(stringResource(R.string.widget_action_remote), M3ExpressiveTokens.AccentPrimary, Icons.Rounded.SettingsRemote, isPhone, onOpenRemote)
            WidgetActionChip(stringResource(R.string.widget_action_hermes), accent, Icons.Rounded.AutoAwesome, isPhone, onOpenHermes)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WidgetCustomizeBar(
    isPinned: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    isPhone: Boolean = true,
    onTogglePin: () -> Unit,
    onHide: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        WidgetActionChip(
            label = stringResource(if (isPinned) R.string.widget_unpin else R.string.widget_pin),
            accent = if (isPinned) FaserfDarkColors.Warn else M3ExpressiveTokens.OnSurfaceSubtle,
            icon = Icons.Rounded.PushPin,
            isPhone = isPhone,
            onClick = onTogglePin,
        )
        if (canMoveUp) WidgetActionChip(stringResource(R.string.widget_move_up), M3ExpressiveTokens.OnSurfaceSubtle, Icons.Rounded.ArrowUpward, isPhone, onMoveUp)
        if (canMoveDown) WidgetActionChip(stringResource(R.string.widget_move_down), M3ExpressiveTokens.OnSurfaceSubtle, Icons.Rounded.ArrowDownward, isPhone, onMoveDown)
        WidgetActionChip(stringResource(R.string.widget_hide), M3ExpressiveTokens.AccentDanger, Icons.Rounded.VisibilityOff, isPhone, onHide)
    }
}
