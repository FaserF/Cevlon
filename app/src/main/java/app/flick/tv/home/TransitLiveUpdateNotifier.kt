// SPDX-License-Identifier: MIT
package app.flick.tv.home

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.flick.tv.R
import de.faserf.integration.transit.TransitDeparture
import de.faserf.notify.NotificationStyle
import de.faserf.notify.android.Android18StyleBuilder
import de.faserf.notify.android.FaserfNotificationChannelRegistry
import de.faserf.notify.android.ProgressSegmentSpec
import de.faserf.notify.android.RichNotificationAction
import de.faserf.notify.android.RichNotificationDispatcher
import de.faserf.notify.android.RichNotificationRequest
import java.time.Instant
import java.time.ZoneId

/**
 * Pure policy + publisher for Android 15/16 promoted Live Updates showing tracked or
 * commute-hour Transit departures (defaults to [TransitLiveUpdateMode.PINNED_ONLY]).
 */
object TransitLiveUpdateNotifier {
    const val NOTIFICATION_ID = 7120
    const val GROUP_KEY = "live_updates:transit"
    const val WINDOW_AFTER_WALK_MINUTES = 15
    const val ACTION_STOP_TRANSIT_LIVE = "transit:stop_live"

    data class ImminentSnapshot(
        val station: String,
        val lineLabel: String,
        val destination: String,
        val minutesUntil: Int,
        val walkMinutes: Int,
        val delayMinutes: Int,
        val platform: String,
        val progressPercent: Int,
        val chipText: String,
    )

    /** Pure evaluation helper used by both runtime publishing and unit tests. */
    fun evaluate(
        station: String,
        departure: TransitDeparture,
        minutesUntil: Int,
        walkMinutes: Int,
        delayMinutes: Int,
    ): ImminentSnapshot? {
        if (departure.isCancelled) return null
        val safeWalk = walkMinutes.coerceIn(1, 45)
        val maxWindow = safeWalk + WINDOW_AFTER_WALK_MINUTES
        if (minutesUntil < 0 || minutesUntil > maxWindow) return null
        val elapsed = (maxWindow - minutesUntil).coerceIn(0, maxWindow)
        val progress = ((elapsed * 100) / maxWindow).coerceIn(5, 100)
        val chip = Android18StyleBuilder.formatLiveChipText(if (minutesUntil == 0) "NOW" else "${minutesUntil}m", 7)
        return ImminentSnapshot(
            station = station.trim(),
            lineLabel = departure.train.trim().ifBlank { "Transit" },
            destination = departure.destination.trim(),
            minutesUntil = minutesUntil,
            walkMinutes = safeWalk,
            delayMinutes = delayMinutes.coerceAtLeast(0),
            platform = departure.platform.trim(),
            progressPercent = progress,
            chipText = chip,
        )
    }

    /** Evaluation helper for explicitly tracked trips (supports up to 90 min horizon). */
    fun evaluateTracked(
        station: String,
        departure: TransitDeparture,
        minutesUntil: Int,
        walkMinutes: Int,
        delayMinutes: Int,
        maxWindowMinutes: Int = TransitLiveUpdatePolicy.TRACKED_MAX_WINDOW_MIN,
    ): ImminentSnapshot? {
        if (departure.isCancelled) return null
        val safeWalk = walkMinutes.coerceIn(1, 45)
        val maxWin = maxWindowMinutes.coerceAtLeast(safeWalk + WINDOW_AFTER_WALK_MINUTES)
        if (minutesUntil < 0 || minutesUntil > maxWin) return null
        val elapsed = (maxWin - minutesUntil).coerceIn(0, maxWin)
        val progress = ((elapsed * 100) / maxWin).coerceIn(5, 100)
        val chip = Android18StyleBuilder.formatLiveChipText(if (minutesUntil == 0) "NOW" else "${minutesUntil}m", 7)
        return ImminentSnapshot(
            station = station.trim(),
            lineLabel = departure.train.trim().ifBlank { "Transit" },
            destination = departure.destination.trim(),
            minutesUntil = minutesUntil,
            walkMinutes = safeWalk,
            delayMinutes = delayMinutes.coerceAtLeast(0),
            platform = departure.platform.trim(),
            progressPercent = progress,
            chipText = chip,
        )
    }

    internal fun update(
        context: Context,
        enabled: Boolean,
        dbfState: DbfWidgetState?,
        german: Boolean,
    ) {
        if (!enabled || dbfState == null) {
            cancel(context)
            return
        }
        val nowMs = System.currentTimeMillis()
        val mode = TransitLiveUpdateStore.getMode(context)
        val pinned = TransitLiveUpdateStore.getPinnedTrip(context, nowMs)
        val dismissedUntil = TransitLiveUpdateStore.getDismissedUntilMs(context)
        val dndActive = runCatching { de.faserf.hamqtt.dnd.CevlonDndCoordinator.isActiveForDevice() }.getOrDefault(false)
        val raw = dbfState.board.departures.ifEmpty { dbfState.displayDepartures }
        val upcoming = TransitDepartureTimeHelper.resolveUpcoming(raw, dbfState.board.fetchedAtMs, nowMs, german = german)
        val selection = TransitLiveUpdatePolicy.selectDepartureForLiveUpdate(
            mode = mode,
            station = dbfState.board.station,
            upcoming = upcoming,
            pinned = pinned,
            dndActive = dndActive,
            nowZoned = Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault()),
            dismissedUntilMs = dismissedUntil,
            nowMs = nowMs,
        ) ?: run {
            cancel(context)
            return
        }
        val chosen = selection.resolved
        val snap = if (selection.isPinned) {
            evaluateTracked(
                station = dbfState.board.station,
                departure = chosen.departure,
                minutesUntil = chosen.minutesUntil,
                walkMinutes = dbfState.walkMinutes,
                delayMinutes = chosen.delayMinutes,
            )
        } else {
            evaluate(
                station = dbfState.board.station,
                departure = chosen.departure,
                minutesUntil = chosen.minutesUntil,
                walkMinutes = dbfState.walkMinutes,
                delayMinutes = chosen.delayMinutes,
            )
        }
        if (snap == null) {
            cancel(context)
            return
        }
        publishSnapshot(context, snap, isPinned = selection.isPinned, german = german)
    }

    /** Immediately posts a tracked-trip Live Update when the user taps "Track live" in Transit. */
    fun publishPinnedNow(
        context: Context,
        station: String,
        departure: TransitDeparture,
        walkMinutes: Int,
        german: Boolean,
    ) {
        val mins = (departure.minutesUntilDeparture ?: return).coerceAtLeast(0)
        val snap = evaluateTracked(
            station = station,
            departure = departure,
            minutesUntil = mins,
            walkMinutes = walkMinutes,
            delayMinutes = departure.effectiveDelayMinutes,
        ) ?: return
        publishSnapshot(context, snap, isPinned = true, german = german)
    }

    private fun publishSnapshot(
        context: Context,
        snap: ImminentSnapshot,
        isPinned: Boolean,
        german: Boolean,
    ) {
        val openPi = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(Intent.ACTION_VIEW, Uri.parse("faserf-app://transit")).apply {
                setPackage(context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val segColor = when {
            snap.minutesUntil < snap.walkMinutes -> 0xFFF87171.toInt()
            snap.minutesUntil <= snap.walkMinutes + 4 -> 0xFFFBBF24.toInt()
            else -> 0xFF34D399.toInt()
        }
        val title = listOf(snap.lineLabel, snap.destination).filter(String::isNotBlank).joinToString(" → ")
        val body = buildList {
            if (snap.station.isNotBlank()) add(snap.station)
            if (snap.platform.isNotBlank()) add(if (german) "Gl. ${snap.platform}" else "Plat. ${snap.platform}")
            if (snap.delayMinutes > 0) add("+${snap.delayMinutes}m")
            add(if (german) "${snap.walkMinutes} Min. Weg" else "${snap.walkMinutes}m walk")
        }.joinToString(" · ")
        val subText = if (isPinned) {
            if (german) "Verfolgte Abfahrt" else "Tracked departure"
        } else {
            if (german) "Abfahrt" else "Departure"
        }
        RichNotificationDispatcher.publish(
            context,
            RichNotificationRequest(
                channelId = FaserfNotificationChannelRegistry.CH_LIVE_UPDATES,
                notificationId = NOTIFICATION_ID,
                groupKey = GROUP_KEY,
                groupSummaryTitle = if (german) "ÖPNV" else "Transit",
                smallIconRes = R.drawable.ic_stat_transit,
                subText = subText,
                title = title,
                body = body,
                ongoing = true,
                silent = true,
                timeoutMs = ((snap.minutesUntil + 2) * 60_000L).coerceAtLeast(120_000L),
                progress = snap.progressPercent,
                progressMax = 100,
                progressSegments = listOf(ProgressSegmentSpec(100, segColor)),
                promotedShortText = snap.chipText,
                style = NotificationStyle.PROGRESS,
                category = Notification.CATEGORY_PROGRESS,
                contentIntent = openPi,
                actionReceiverPackage = context.packageName,
                actions = listOf(
                    RichNotificationAction(
                        id = ACTION_STOP_TRANSIT_LIVE,
                        label = if (german) "Beenden" else "Stop tracking",
                        semanticAction = "dismiss",
                    ),
                ),
            ),
        )
    }

    fun cancel(context: Context) {
        RichNotificationDispatcher.cancel(context, NOTIFICATION_ID)
    }
}
