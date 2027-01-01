// SPDX-License-Identifier: MIT
package app.flick.tv.home

import android.content.Context
import android.content.SharedPreferences
import de.faserf.integration.transit.TransitDeparture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime

enum class TransitLiveUpdateMode(val id: String, val labelEn: String, val labelDe: String) {
    PINNED_ONLY("pinned_only", "Tracked trips only (Recommended)", "Nur verfolgte Fahrten (Empfohlen)"),
    COMMUTE_HOURS("commute_hours", "Weekday commute hours + tracked", "Pendlerzeiten (Mo–Fr) + verfolgte"),
    OFF("off", "Off", "Aus"),
    ;

    companion object {
        fun fromId(raw: String?): TransitLiveUpdateMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: PINNED_ONLY
    }
}

data class PinnedTransitTrip(
    val station: String,
    val train: String,
    val destination: String,
    val scheduledDeparture: String = "",
    val pinnedAtMs: Long = 0L,
    val expiresAtMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("station", station)
        .put("train", train)
        .put("destination", destination)
        .put("scheduledDeparture", scheduledDeparture)
        .put("pinnedAtMs", pinnedAtMs)
        .put("expiresAtMs", expiresAtMs)

    companion object {
        fun fromJson(obj: JSONObject): PinnedTransitTrip? {
            val train = obj.optString("train").trim()
            val dest = obj.optString("destination").trim()
            if (train.isEmpty() && dest.isEmpty()) return null
            return PinnedTransitTrip(
                station = obj.optString("station").trim(),
                train = train,
                destination = dest,
                scheduledDeparture = obj.optString("scheduledDeparture").trim(),
                pinnedAtMs = obj.optLong("pinnedAtMs", 0L),
                expiresAtMs = obj.optLong("expiresAtMs", 0L),
            )
        }
    }
}

/**
 * Pure policy preventing 24/7 automatic S-Bahn Live Update spam.
 * Default mode is [TransitLiveUpdateMode.PINNED_ONLY] (explicitly tracked trips only).
 */
internal object TransitLiveUpdatePolicy {
    private val MORNING_START = LocalTime.of(6, 30)
    private val MORNING_END = LocalTime.of(9, 30)
    private val EVENING_START = LocalTime.of(16, 30)
    private val EVENING_END = LocalTime.of(19, 30)
    const val TRACKED_MAX_WINDOW_MIN = 90
    private const val PIN_GRACE_MS = 5L * 60_000L

    data class SelectionResult(
        val resolved: TransitDepartureTimeHelper.ResolvedDeparture,
        val isPinned: Boolean,
    )

    fun isCommuteWindow(localNow: ZonedDateTime): Boolean {
        val day = localNow.dayOfWeek
        if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) return false
        val t = localNow.toLocalTime()
        val inMorning = !t.isBefore(MORNING_START) && !t.isAfter(MORNING_END)
        val inEvening = !t.isBefore(EVENING_START) && !t.isAfter(EVENING_END)
        return inMorning || inEvening
    }

    fun matchesPinnedTrip(
        pinned: PinnedTransitTrip,
        station: String,
        departure: TransitDeparture,
    ): Boolean {
        if (pinned.station.isNotBlank() && station.isNotBlank() &&
            !pinned.station.equals(station.trim(), ignoreCase = true)
        ) {
            return false
        }
        val lineMatch = pinned.train.isBlank() ||
            pinned.train.replace(" ", "").equals(departure.train.replace(" ", ""), ignoreCase = true)
        if (!lineMatch) return false
        val pDest = pinned.destination.trim().lowercase()
        val dDest = departure.destination.trim().lowercase()
        val destMatch = pDest.isEmpty() || dDest.contains(pDest) || pDest.contains(dDest)
        if (!destMatch) return false
        if (pinned.scheduledDeparture.isNotBlank() && departure.scheduledDeparture.isNotBlank()) {
            return pinned.scheduledDeparture.trim() == departure.scheduledDeparture.trim()
        }
        return true
    }

    fun matchesPinnedTrip(
        pinned: PinnedTransitTrip?,
        station: String,
        train: String,
        destination: String,
        scheduledDeparture: String,
    ): Boolean {
        if (pinned == null) return false
        return matchesPinnedTrip(
            pinned = pinned,
            station = station,
            departure = TransitDeparture(
                train = train,
                destination = destination,
                scheduledDeparture = scheduledDeparture,
            ),
        )
    }

    fun shouldAutoPublish(
        mode: TransitLiveUpdateMode,
        dndActive: Boolean,
        nowZoned: ZonedDateTime,
        dismissedUntilMs: Long,
        nowMs: Long,
    ): Boolean = when (mode) {
        TransitLiveUpdateMode.OFF, TransitLiveUpdateMode.PINNED_ONLY -> false
        TransitLiveUpdateMode.COMMUTE_HOURS ->
            !dndActive && nowMs >= dismissedUntilMs && isCommuteWindow(nowZoned)
    }

    fun selectDepartureForLiveUpdate(
        mode: TransitLiveUpdateMode,
        station: String,
        upcoming: List<TransitDepartureTimeHelper.ResolvedDeparture>,
        pinned: PinnedTransitTrip?,
        dndActive: Boolean,
        nowZoned: ZonedDateTime,
        dismissedUntilMs: Long,
        nowMs: Long,
    ): SelectionResult? {
        if (mode == TransitLiveUpdateMode.OFF) return null
        if (pinned != null && nowMs <= pinned.expiresAtMs) {
            val matched = upcoming.firstOrNull { cand ->
                !cand.departure.isCancelled &&
                    cand.minutesUntil in 0..TRACKED_MAX_WINDOW_MIN &&
                    matchesPinnedTrip(pinned, station, cand.departure)
            }
            if (matched != null) return SelectionResult(matched, isPinned = true)
            if (nowMs > pinned.pinnedAtMs + PIN_GRACE_MS) return null
        }
        if (!shouldAutoPublish(mode, dndActive, nowZoned, dismissedUntilMs, nowMs)) return null
        val primary = TransitDepartureTimeHelper.pickPrimaryNext(upcoming) ?: return null
        return SelectionResult(primary, isPinned = false)
    }
}

/** Persistent preferences & active tracked-trip store for opt-in Transit Live Updates. */
object TransitLiveUpdateStore {
    private const val PREFS_NAME = "cevlon_transit_live_prefs"
    private const val KEY_MODE = "transit_live_mode"
    private const val KEY_PINNED = "transit_pinned_trip_json"
    private const val KEY_DISMISSED_UNTIL = "transit_dismissed_until_ms"

    @Volatile private var prefs: SharedPreferences? = null
    private val _mode = MutableStateFlow(TransitLiveUpdateMode.PINNED_ONLY)
    val mode: StateFlow<TransitLiveUpdateMode> = _mode.asStateFlow()
    private val _pinnedTrip = MutableStateFlow<PinnedTransitTrip?>(null)
    val pinnedTrip: StateFlow<PinnedTransitTrip?> = _pinnedTrip.asStateFlow()

    fun init(context: Context) {
        if (prefs != null) return
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp
        _mode.value = TransitLiveUpdateMode.fromId(sp.getString(KEY_MODE, null))
        val raw = sp.getString(KEY_PINNED, null)
        val parsed = raw?.takeIf(String::isNotBlank)?.let {
            runCatching { PinnedTransitTrip.fromJson(JSONObject(it)) }.getOrNull()
        }
        _pinnedTrip.value = parsed?.takeIf { it.expiresAtMs > System.currentTimeMillis() }
    }

    fun getMode(context: Context): TransitLiveUpdateMode {
        init(context)
        return _mode.value
    }

    fun setMode(context: Context, mode: TransitLiveUpdateMode) {
        init(context)
        prefs?.edit()?.putString(KEY_MODE, mode.id)?.apply()
        _mode.value = mode
        if (mode == TransitLiveUpdateMode.OFF || (mode == TransitLiveUpdateMode.PINNED_ONLY && _pinnedTrip.value == null)) {
            TransitLiveUpdateNotifier.cancel(context)
        }
    }

    fun getPinnedTrip(context: Context, nowMs: Long = System.currentTimeMillis()): PinnedTransitTrip? {
        init(context)
        val cur = _pinnedTrip.value ?: return null
        if (nowMs > cur.expiresAtMs) {
            prefs?.edit()?.remove(KEY_PINNED)?.apply()
            _pinnedTrip.value = null
            return null
        }
        return cur
    }

    fun getDismissedUntilMs(context: Context): Long {
        init(context)
        return prefs?.getLong(KEY_DISMISSED_UNTIL, 0L) ?: 0L
    }

    fun pinDeparture(
        context: Context,
        station: String,
        departure: TransitDeparture,
        nowMs: Long = System.currentTimeMillis(),
    ): PinnedTransitTrip {
        init(context)
        val mins = (departure.minutesUntilDeparture ?: 30).coerceIn(5, 120)
        val trip = PinnedTransitTrip(
            station = station.trim(),
            train = departure.train.trim(),
            destination = departure.destination.trim(),
            scheduledDeparture = departure.scheduledDeparture.trim(),
            pinnedAtMs = nowMs,
            expiresAtMs = nowMs + (mins + 5) * 60_000L,
        )
        prefs?.edit()
            ?.putString(KEY_PINNED, trip.toJson().toString())
            ?.remove(KEY_DISMISSED_UNTIL)
            ?.apply()
        _pinnedTrip.value = trip
        return trip
    }

    fun unpinAndDismiss(context: Context, suppressCommuteMs: Long = 2L * 3_600_000L) {
        init(context)
        val until = System.currentTimeMillis() + suppressCommuteMs.coerceAtLeast(0L)
        prefs?.edit()
            ?.remove(KEY_PINNED)
            ?.putLong(KEY_DISMISSED_UNTIL, until)
            ?.apply()
        _pinnedTrip.value = null
        TransitLiveUpdateNotifier.cancel(context)
    }

    /** Toggles live tracking for a departure from the Transit UI (`de.faserf.transit` model). */
    fun toggleTrackedFromUi(
        context: Context,
        station: String,
        dep: de.faserf.transit.TransitDeparture,
        walkMinutes: Int,
        german: Boolean,
    ): Boolean {
        val cur = getPinnedTrip(context)
        if (TransitLiveUpdatePolicy.matchesPinnedTrip(cur, station, dep.train, dep.destination, dep.scheduledDeparture)) {
            unpinAndDismiss(context, suppressCommuteMs = 0L)
            return false
        }
        val mapped = TransitDeparture(
            train = dep.train,
            destination = dep.destination,
            platform = dep.platform,
            scheduledPlatform = dep.scheduledPlatform,
            scheduledDeparture = dep.scheduledDeparture,
            scheduledArrival = dep.scheduledArrival,
            delayDepartureMinutes = dep.delayDepartureMinutes,
            delayArrivalMinutes = dep.delayArrivalMinutes,
            minutesUntilDeparture = dep.minutesUntilDeparture,
            isCancelled = dep.isCancelled,
            via = dep.via,
            messages = dep.messages,
            occupancy = dep.occupancy,
        )
        pinDeparture(context, station, mapped)
        TransitLiveUpdateNotifier.publishPinnedNow(context, station, mapped, walkMinutes, german)
        return true
    }
}
