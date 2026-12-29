// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.weather.WeatherReading
import de.faserf.common.news.NewsArticle
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.widgetui.FaserfWidgetSurface
import java.util.Calendar

/**
 * Time-of-day intelligent pulse card inside Cevlon Hub blending Weather (atmospheric glow),
 * DB Commute, Next Calendar, Smart Home status, and the top personalized story.
 */
@Composable
internal fun CevlonSmartBriefingCard(
    weather: WeatherReading?,
    haEntities: List<HaLiveEntity>,
    topStory: NewsArticle?,
    nextEventTitle: String,
    nextDepartureLabel: String,
    german: Boolean,
    calmMode: Boolean,
    onOpenStory: (NewsArticle) -> Unit,
    onOpenSmartHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val isMorning = hour in 5..11
    val isEvening = hour !in 5..17
    val activeLights = haEntities.count { it.domain == "light" && it.state.equals("on", true) }
    val cs = MaterialTheme.colorScheme

    val ambientTint = when {
        weather != null && weather.code >= 61 -> Color(0xFF38BDF8)
        weather != null && weather.isDay && weather.code <= 2 -> Color(0xFFF59E0B)
        isEvening -> Color(0xFF818CF8)
        else -> cs.primary
    }
    val heading = when {
        isMorning -> if (german) "Morgen-Briefing" else "Morning Briefing"
        isEvening -> if (german) "Abend-Überblick" else "Evening Digest"
        else -> if (german) "Dein Moment" else "Your Pulse"
    }
    val rationale = when {
        isMorning && nextDepartureLabel.isNotBlank() -> if (german) "Arbeitsweg" else "Morning commute"
        isEvening && activeLights > 0 -> if (german) "Zuhause aktiv" else "Evening home"
        topStory?.reasonLabel?.isNotBlank() == true -> topStory.reasonLabel
        else -> if (german) "Personalisiert" else "Personalized"
    }

    FaserfWidgetSurface(
        modifier = modifier.fillMaxWidth(),
        healthAccent = cs.primary,
        ambientTint = null,
        isHero = true,
    ) { _, _ ->
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (weather != null) {
                BriefingPill(Icons.Rounded.Cloud, "${weather.temperature}°", cs.primary)
            }
            if (nextDepartureLabel.isNotBlank()) {
                BriefingPill(Icons.Rounded.Train, nextDepartureLabel, cs.primary)
            }
            if (nextEventTitle.isNotBlank()) {
                BriefingPill(Icons.Rounded.CalendarMonth, nextEventTitle, cs.secondary, Modifier.weight(1f, fill = false))
            }
            if (activeLights > 0 || (isEvening && haEntities.isNotEmpty())) {
                BriefingPill(
                    Icons.Rounded.Home,
                    if (german) "$activeLights Lichter" else "$activeLights lights",
                    cs.primary,
                    onClick = onOpenSmartHome,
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
        Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
