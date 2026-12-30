// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.home.TransitDepartureTimeHelper.ResolvedDeparture
import app.flick.tv.phone.ai.AiProvenanceBadge
import app.flick.tv.phone.ai.OnDeviceAiSummaryCoordinator
import app.flick.tv.weather.WeatherReading
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.news.NewsArticle
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.pixelai.AiSummaryResult
import de.faserf.widgetui.FaserfWidgetSurface
import java.util.Calendar

/**
 * Time-of-day intelligent pulse card inside Cevlon Hub blending Weather,
 * DB Commute, Next Calendar, Smart Home status, and the top personalized story.
 * Every pill, badge, and headline is directly interactive.
 */
@Composable
internal fun CevlonSmartBriefingCard(
    weather: WeatherReading?,
    haEntities: List<HaLiveEntity>,
    topStory: NewsArticle?,
    nextEventTitle: String,
    nextDeparture: ResolvedDeparture?,
    german: Boolean,
    calmMode: Boolean,
    onOpenStory: (NewsArticle) -> Unit,
    onOpenSmartHome: () -> Unit,
    modifier: Modifier = Modifier,
    haWeatherFallback: String = "",
    onOpenWeather: () -> Unit = {},
    onOpenTransit: () -> Unit = {},
    onOpenCalendar: () -> Unit = {},
    ecoConfig: FaserfRuntimeConfig? = null,
) {
    val ctx = LocalContext.current
    val coordinator = remember(ctx) { OnDeviceAiSummaryCoordinator.get(ctx) }
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val isMorning = hour in 5..11
    val isEvening = hour !in 5..17
    val activeLights = haEntities.count { it.domain == "light" && it.state.equals("on", true) }
    val cs = MaterialTheme.colorScheme

    val heading = when {
        isMorning -> if (german) "Morgen-Briefing" else "Morning Briefing"
        isEvening -> if (german) "Abend-Überblick" else "Evening Digest"
        else -> if (german) "Dein Moment" else "Your Pulse"
    }
    val isCommuteMode = isMorning && nextDeparture != null
    val isEveningHome = isEvening && activeLights > 0
    val rationale = when {
        isCommuteMode -> if (german) "Arbeitsweg" else "Morning commute"
        isEveningHome -> if (german) "Zuhause aktiv" else "Evening home"
        topStory?.reasonLabel?.isNotBlank() == true -> topStory.reasonLabel
        else -> if (german) "Personalisiert" else "Personalized"
    }
    val rationaleClick: (() -> Unit)? = when {
        isCommuteMode -> onOpenTransit
        isEveningHome -> onOpenSmartHome
        topStory != null -> { { onOpenStory(topStory) } }
        else -> null
    }
    val weatherLabel = weather?.let { "${it.temperature}°" } ?: haWeatherFallback.takeIf(String::isNotBlank)
    var aiBriefing by remember { mutableStateOf<AiSummaryResult?>(null) }
    val briefingKey = "${hour}|$weatherLabel|${nextDeparture?.compactLabel}|$nextEventTitle|$activeLights|${topStory?.title}"
    LaunchedEffect(briefingKey) {
        coordinator.maybePrepareOnWifi()
        aiBriefing = coordinator.summarizeDailyBriefing(
            weatherLabel = weatherLabel,
            nextDepartureLabel = nextDeparture?.compactLabel,
            nextEventTitle = nextEventTitle,
            activeLights = activeLights,
            topStoryTitle = topStory?.title,
            german = german,
            ecoConfig = ecoConfig,
        )
    }

    FaserfWidgetSurface(
        modifier = modifier.fillMaxWidth(),
        healthAccent = cs.primary,
        ambientTint = null,
        isHero = true,
    ) { _, _ ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier.size(26.dp).clip(CircleShape).background(cs.primaryContainer.copy(alpha = 0.78f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(15.dp))
            }
            Text(heading, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = cs.onSurface, modifier = Modifier.weight(1f))
            Text(
                text = rationale,
                color = cs.onSecondaryContainer,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(cs.secondaryContainer.copy(alpha = 0.80f))
                    .let { m -> if (rationaleClick != null) m.clickable(onClick = rationaleClick) else m }
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!weatherLabel.isNullOrBlank()) {
                BriefingPill(
                    icon = Icons.Rounded.Cloud,
                    label = weatherLabel,
                    tint = Color(0xFF38BDF8),
                    onClick = onOpenWeather,
                )
            }
            if (nextDeparture != null) {
                val depColor = departureStatusColor(nextDeparture)
                BriefingPill(
                    icon = Icons.Rounded.Train,
                    label = nextDeparture.compactLabel,
                    badge = nextDeparture.delayBadge,
                    tint = depColor,
                    onClick = onOpenTransit,
                )
            }
            if (nextEventTitle.isNotBlank()) {
                BriefingPill(
                    icon = Icons.Rounded.CalendarMonth,
                    label = nextEventTitle,
                    tint = Color(0xFFA78BFA),
                    onClick = onOpenCalendar,
                )
            }
            if (activeLights > 0 || (isEvening && haEntities.isNotEmpty())) {
                BriefingPill(
                    icon = Icons.Rounded.Home,
                    label = if (german) "$activeLights Lichter" else "$activeLights lights",
                    tint = Color(0xFFF59E0B),
                    onClick = onOpenSmartHome,
                )
            }
        }

        aiBriefing?.takeIf { it.text.isNotBlank() }?.let { brief ->
            androidx.compose.foundation.layout.Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.tertiaryContainer.copy(alpha = 0.24f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AiProvenanceBadge(brief.tier)
                Text(
                    text = brief.text,
                    color = cs.onSurface,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (topStory != null && !calmMode) {
            Text(
                text = topStory.title,
                color = cs.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .clickable { onOpenStory(topStory) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun BriefingPill(
    icon: ImageVector,
    label: String,
    tint: Color,
    modifier: Modifier = Modifier,
    badge: String = "",
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(tint.copy(alpha = 0.14f))
            .let { m -> if (onClick != null) m.clickable(onClick = onClick) else m }
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(13.dp))
        Text(
            text = label,
            style = TextStyle(
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (badge.isNotBlank()) {
            Text(
                text = badge,
                style = TextStyle(
                    color = tint,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum",
                ),
                maxLines = 1,
            )
        }
    }
}
