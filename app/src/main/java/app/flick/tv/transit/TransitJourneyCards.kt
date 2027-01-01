// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.transit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DirectionsTransit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.NotificationAdd
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.TransferWithinAStation
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.transit.TransitDeparture
import de.faserf.transit.TransitJourney
import de.faserf.transit.TransitJourneyLeg
import de.faserf.transit.TransitLocationResolver
import de.faserf.transit.TransitMapsDeepLink
import de.faserf.transit.TransitReachability
import de.faserf.transit.TransitTransferRisk
import java.time.Duration
import java.time.OffsetDateTime
import java.util.Locale
import kotlin.math.roundToInt

/** Modern expandable A→B journey card with ML reliability score, DBF live badge, and Google Maps transit button. */
@Composable
internal fun TransitJourneyCard(
    journey: TransitJourney,
    german: Boolean,
    arriveBy: Boolean,
    onOpenUrl: (String) -> Unit,
) {
    var expanded by remember(journey.refreshToken) { mutableStateOf(false) }
    val first = journey.firstLeg ?: return
    val last = journey.lastLeg ?: first
    val depTime = first.departureIso.hhmm()
    val arrTime = last.arrivalIso.hhmm()
    val durationLabel = computeDurationLabel(first.departureIso, last.arrivalIso)
    val transfersText = when (journey.transfersCount) {
        0 -> if (german) "Direkt" else "Direct"
        1 -> if (german) "1 Umstieg" else "1 transfer"
        else -> if (german) "${journey.transfersCount} Umstiege" else "${journey.transfersCount} transfers"
    }
    val mapsUrl = remember(journey, arriveBy) { TransitMapsDeepLink.journeyUrl(journey, arriveBy) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF131B2E))
            .border(1.dp, if (journey.isCancelled) Color(0xFFEF4444).copy(alpha = 0.6f) else Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
            .clickable { expanded = !expanded }
            .padding(14.dp),
    ) {
        // Top row: times + duration + live/reliability badges
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "$depTime → $arrTime",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.width(8.dp))
            if (durationLabel.isNotBlank()) {
                Text(text = durationLabel, color = Color(0xFF94A3B8), fontSize = 13.sp)
            }
            Spacer(Modifier.weight(1f))
            if (journey.hasLiveEnrichment) {
                TransitPill("LIVE", Color(0xFF059669))
                Spacer(Modifier.width(6.dp))
            }
            journey.minTransferScore?.let { score ->
                val pct = (score * 100.0).roundToInt()
                val color = transferRiskColor(journey.transferRisk)
                TransitPill("$pct%", color)
            }
        }

        Spacer(Modifier.height(8.dp))
        // Product pills chain + transfers summary
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            journey.trainLegs.forEachIndexed { idx, leg ->
                if (idx > 0) Text("›", color = Color(0xFF64748B), fontSize = 14.sp)
                TransitPill(
                    text = leg.lineName.ifBlank { leg.productName.ifBlank { "?" } },
                    color = productColor(leg.productName, leg.lineName),
                )
            }
            Spacer(Modifier.weight(1f))
            Text(transfersText, color = Color(0xFF94A3B8), fontSize = 12.sp)
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = Color(0xFF94A3B8),
                modifier = Modifier.size(18.dp),
            )
        }

        // First-leg platform & live delay summary + Google Maps button
        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val platformText = buildPlatformText(first, german)
            val delay = first.liveDelayMinutes ?: 0
            val statusColor = when {
                first.isCancelled -> Color(0xFFEF4444)
                delay >= 5 -> Color(0xFFF59E0B)
                else -> Color(0xFF34D399)
            }
            Text(
                text = buildString {
                    append(first.originName)
                    if (platformText.isNotBlank()) append(" · $platformText")
                    if (first.isCancelled) append(if (german) " · Ausfall" else " · Cancelled")
                    else if (delay > 0) append(" · +$delay'")
                },
                color = if (first.isCancelled || delay >= 5) statusColor else Color(0xFFCBD5E1),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (onToggleTrack != null && !dep.isCancelled) {
            IconButton(onClick = onToggleTrack, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = if (isTracked) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationAdd,
                    contentDescription = if (isTracked) {
                        if (german) "Verfolgung beenden" else "Stop tracking"
                    } else {
                        if (german) "Live verfolgen" else "Track live"
                    },
                    tint = if (isTracked) Color(0xFFFBBF24) else Color(0xFF94A3B8),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (mapsUrl.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = { onOpenUrl(mapsUrl) },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF38BDF8)),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(30.dp),
                ) {
                    Icon(Icons.Rounded.Map, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (german) "Maps (ÖPNV)" else "Maps (Transit)", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.padding(top = 12.dp)) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                Spacer(Modifier.height(10.dp))
                journey.legs.forEach { leg ->
                    JourneyLegTimelineRow(leg = leg, german = german)
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun JourneyLegTimelineRow(leg: TransitJourneyLeg, german: Boolean) {
    if (leg.isTransfer) {
        val scorePct = leg.transferScore?.let { " · ${(it * 100.0).roundToInt()}%" }.orEmpty()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(transferRiskColor(leg.transferRisk).copy(alpha = 0.14f))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.TransferWithinAStation, null, tint = transferRiskColor(leg.transferRisk), modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = (if (german) "Umstieg ${leg.transferDurationMinutes} min" else "Transfer ${leg.transferDurationMinutes} min") + scorePct,
                color = transferRiskColor(leg.transferRisk),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        return
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.DirectionsTransit, null, tint = productColor(leg.productName, leg.lineName), modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = "${leg.lineName} → ${leg.direction.ifBlank { leg.destinationName }}",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            leg.departureDelayPrediction?.let { pred ->
                val p5 = (pred.probabilityAtLeast(5) * 100.0).roundToInt()
                if (p5 >= 15) {
                    TransitPill(
                        text = if (german) "$p5% ≥5'" else "$p5% ≥5'",
                        color = if (p5 >= 40) Color(0xFFEF4444) else Color(0xFFF59E0B),
                    )
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = "${leg.departureIso.hhmm()} ${leg.originName} ${buildPlatformText(leg, german)}  →  ${leg.arrivalIso.hhmm()} ${leg.destinationName}",
            color = Color(0xFF94A3B8),
            fontSize = 12.sp,
        )
        leg.remarks.firstOrNull()?.let { remark ->
            Text(text = remark, color = Color(0xFFFBBF24), fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Single live departure row with leave-now advice, platform-change badge, and compact Google Maps button. */
@Composable
internal fun LiveDepartureRow(
    station: String,
    dep: TransitDeparture,
    walkMinutes: Int,
    german: Boolean,
    onOpenUrl: (String) -> Unit,
    isTracked: Boolean = false,
    onToggleTrack: (() -> Unit)? = null,
) {
    val advice = remember(dep, walkMinutes, german) {
        TransitLocationResolver.computeWalkAdvice(dep, walkMinutes, german)
    }
    val mapsUrl = remember(station, dep) { TransitMapsDeepLink.departureUrl(station, dep) }
    val statusColor = when {
        dep.isCancelled -> Color(0xFFEF4444)
        dep.effectiveDelayMinutes >= 5 -> Color(0xFFF59E0B)
        else -> Color(0xFF34D399)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF131B2E))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TransitPill(dep.train.ifBlank { "?" }, productColor(dep.productClass, dep.train))
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = dep.destination,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val platform = when {
                dep.platformChanged -> if (german) "Gl. ${dep.platform} (statt ${dep.scheduledPlatform})" else "Pl. ${dep.platform} (was ${dep.scheduledPlatform})"
                dep.platform.isNotBlank() -> if (german) "Gl. ${dep.platform}" else "Pl. ${dep.platform}"
                else -> ""
            }
            val sub = listOfNotNull(
                dep.scheduledDeparture.takeIf(String::isNotBlank),
                platform.takeIf(String::isNotBlank),
                advice.label.takeIf(String::isNotBlank),
            ).joinToString(" · ")
            Text(
                text = sub,
                color = when (advice.reachability) {
                    TransitReachability.LEAVE_NOW -> Color(0xFFFBBF24)
                    TransitReachability.UNREACHABLE -> Color(0xFF94A3B8)
                    else -> Color(0xFFCBD5E1)
                },
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            dep.primaryMessage?.let { msg ->
                Text(msg, color = Color(0xFFFBBF24), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = when {
                    dep.isCancelled -> if (german) "Ausfall" else "Cancel"
                    dep.effectiveDelayMinutes > 0 -> "+${dep.effectiveDelayMinutes}'"
                    else -> if (german) "OK" else "OK"
                },
                color = statusColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
            dep.minutesUntilDeparture?.takeIf { it >= 0 }?.let { min ->
                Text("in ${min}m", color = Color(0xFF94A3B8), fontSize = 11.sp)
            }
        }
        if (onToggleTrack != null && !dep.isCancelled) {
            IconButton(onClick = onToggleTrack, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = if (isTracked) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationAdd,
                    contentDescription = if (isTracked) {
                        if (german) "Verfolgung beenden" else "Stop tracking"
                    } else {
                        if (german) "Live verfolgen" else "Track live"
                    },
                    tint = if (isTracked) Color(0xFFFBBF24) else Color(0xFF94A3B8),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (mapsUrl.isNotBlank()) {
            IconButton(onClick = { onOpenUrl(mapsUrl) }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Map, contentDescription = if (german) "In Google Maps öffnen" else "Open in Google Maps", tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
internal fun TransitPill(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.22f))
            .border(1.dp, color.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(text = text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

internal fun productColor(product: String, line: String): Color {
    val key = "${product.uppercase(Locale.ROOT)} ${line.uppercase(Locale.ROOT)}"
    return when {
        "ICE" in key -> Color(0xFFEF4444)
        "IC" in key || "EC" in key || "RJ" in key -> Color(0xFFF97316)
        "RE" in key || "RB" in key || "MEX" in key || "ALX" in key -> Color(0xFF60A5FA)
        key.trim().startsWith("S") || "S-BAHN" in key || " S" in key -> Color(0xFF34D399)
        key.trim().startsWith("U") || "U-BAHN" in key -> Color(0xFF38BDF8)
        "BUS" in key -> Color(0xFFC084FC)
        else -> Color(0xFF94A3B8)
    }
}

internal fun transferRiskColor(risk: TransitTransferRisk): Color = when (risk) {
    TransitTransferRisk.SAFE -> Color(0xFF34D399)
    TransitTransferRisk.TIGHT -> Color(0xFFFBBF24)
    TransitTransferRisk.RISKY -> Color(0xFFEF4444)
    TransitTransferRisk.UNKNOWN -> Color(0xFF94A3B8)
}

private fun buildPlatformText(leg: TransitJourneyLeg, german: Boolean): String {
    val word = if (german) "Gl." else "Pl."
    if (leg.departurePlatform.isBlank()) return ""
    return if (leg.departurePlatformChanged) "$word ${leg.departurePlatform} (statt ${leg.plannedDeparturePlatform})"
    else "$word ${leg.departurePlatform}"
}

private fun String.hhmm(): String =
    if (length >= 16 && this[10] == 'T') substring(11, 16) else this

private fun computeDurationLabel(startIso: String, endIso: String): String = runCatching {
    val mins = Duration.between(OffsetDateTime.parse(startIso), OffsetDateTime.parse(endIso)).toMinutes()
    if (mins <= 0) "" else if (mins >= 60) "${mins / 60}h ${mins % 60}m" else "${mins}m"
}.getOrDefault("")
