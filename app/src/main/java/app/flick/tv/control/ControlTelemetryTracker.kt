// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.control

import de.faserf.common.FaserfLogger
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lightweight in-process telemetry ring buffer & sequence counter used by the
 * ADB UI crawler to detect real state changes, no-op clicks, and new warnings/errors.
 */
object ControlTelemetryTracker {
    private const val MAX_EVENTS = 64
    private val seq = AtomicLong(0L)
    private val lock = Any()
    private val events = ArrayDeque<JSONObject>(MAX_EVENTS)

    @Volatile private var baselineSeq: Long = 0L
    @Volatile private var baselineErrors: Int = 0
    @Volatile private var baselineWarns: Int = 0

    fun record(kind: String, detail: String = "") {
        val next = seq.incrementAndGet()
        val entry = JSONObject()
            .put("seq", next)
            .put("ts", System.currentTimeMillis())
            .put("kind", kind)
            .put("detail", detail.take(160))
        synchronized(lock) {
            if (events.size >= MAX_EVENTS) events.removeFirst()
            events.addLast(entry)
        }
    }

    fun currentSeq(): Long = seq.get()

    fun resetBaseline(): JSONObject {
        val counts = safeCounts()
        baselineSeq = seq.get()
        baselineErrors = counts.first
        baselineWarns = counts.second
        return JSONObject()
            .put("ok", true)
            .put("baselineSeq", baselineSeq)
            .put("baselineErrors", baselineErrors)
            .put("baselineWarns", baselineWarns)
    }

    fun pingState(
        overlay: String,
        tab: String,
        isPhone: Boolean,
        topActivity: String?,
    ): JSONObject {
        val (errors, warns) = safeCounts()
        val curSeq = seq.get()
        return JSONObject()
            .put("ok", true)
            .put("eventSeq", curSeq)
            .put("deltaSeq", (curSeq - baselineSeq).coerceAtLeast(0L))
            .put("overlay", overlay)
            .put("tab", tab)
            .put("isPhone", isPhone)
            .put("topActivity", topActivity ?: JSONObject.NULL)
            .put("errorCount", errors)
            .put("warnCount", warns)
            .put("deltaErrors", (errors - baselineErrors).coerceAtLeast(0))
            .put("deltaWarns", (warns - baselineWarns).coerceAtLeast(0))
    }

    fun snapshot(
        overlay: String,
        tab: String,
        isPhone: Boolean,
        topActivity: String?,
    ): JSONObject {
        val recent = synchronized(lock) {
            JSONArray().apply { events.forEach { put(it) } }
        }
        val recentErrors = runCatching {
            JSONArray(FaserfLogger.snapshotJson(20, FaserfLogger.Level.WARNING))
        }.getOrDefault(JSONArray())
        return pingState(overlay, tab, isPhone, topActivity)
            .put("events", recent)
            .put("recentErrors", recentErrors)
    }

    private fun safeCounts(): Pair<Int, Int> = runCatching {
        val c = FaserfLogger.countsJson()
        val errors = c.optInt("ERROR", c.optInt("error", 0))
        val warns = c.optInt("WARNING", c.optInt("WARN", c.optInt("warning", c.optInt("warn", 0))))
        errors to warns
    }.getOrDefault(0 to 0)
}
