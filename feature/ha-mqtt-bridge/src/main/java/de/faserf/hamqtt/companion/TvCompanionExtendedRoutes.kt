// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.companion

import android.content.Context
import de.faserf.hamqtt.AccessibilityRpcHelper
import de.faserf.hamqtt.LauncherAccessibilityService
import de.faserf.hamqtt.phonelink.PhoneLinkConfigStore
import de.faserf.hamqtt.phonelink.PhoneLinkRpcDispatcher
import org.json.JSONArray
import org.json.JSONObject

/**
 * Extended Companion HTTP routes replacing external ADB & mobile-link MCP servers:
 * - GET  /api/v1/ui/tree      (Accessibility tree with redaction, local self-ADB XML fallback)
 * - POST /api/v1/ui/action    (Accessibility node/gesture action, local self-ADB input fallback)
 * - POST /api/v1/remote/tap   (Normalized or pixel tap via Accessibility or local self-ADB)
 * - POST /api/v1/remote/swipe (Normalized or pixel swipe via Accessibility or local self-ADB)
 * - GET/POST /api/v1/logcat   (Bounded logcat with secret redaction via local self-ADB)
 * - POST /api/v1/phone/rpc    (Delegates to PhoneLinkRpcDispatcher with approval gating)
 */
object TvCompanionExtendedRoutes {
    private val SENSITIVE_FIELD_RE = Regex(
        "(?i)\\b(password|passwd|pin|otp|cvv|iban|secret|token|bearer|sk-[a-z0-9_-]{8,})\\b",
    )
    private val NUMERIC_SECRET_RE = Regex("\\b(?:\\d{4}[\\s-]?){3}\\d{4}\\b|\\b\\d{6}\\b")
    private val SAFE_TAG_RE = Regex("^[A-Za-z0-9_.:-]{1,64}$")
    private val SAFE_FILTER_RE = Regex("^[A-Za-z0-9_.:/ -]{1,80}$")

    private val GATED_PHONE_METHODS = setOf(
        "sms_send",
        "send_sms",
        "place_call",
        "set_clipboard",
        "file_write_b64",
        "tv_push_file",
        "file_delete",
        "tv_delete_file",
        "cleanup_execute",
    )

    fun redactText(input: String): String = when {
        input.isEmpty() -> input
        SENSITIVE_FIELD_RE.containsMatchIn(input) -> "[REDACTED]"
        NUMERIC_SECRET_RE.containsMatchIn(input) -> "[REDACTED_NUMERIC]"
        else -> input
    }

    fun redactLogcat(raw: String): String = raw.lineSequence().joinToString("\n") { line ->
        val masked = line.replace(
            Regex("(?i)(bearer\\s+|token=|api_key=|password=|secret=)[A-Za-z0-9._~+/=-]{6,}"),
            "$1[REDACTED]",
        )
        masked
    }

    fun redactUiJson(node: Any?): Any? = when (node) {
        is JSONArray -> JSONArray().also { arr ->
            for (i in 0 until node.length()) arr.put(redactUiJson(node.opt(i)))
        }
        is JSONObject -> JSONObject().also { out ->
            val keys = node.keys()
            val isPw = node.optBoolean("password") || node.optBoolean("is_password")
            while (keys.hasNext()) {
                val k = keys.next()
                val v = node.opt(k)
                if (k in setOf("text", "desc", "content_desc", "hint", "value") && v is String) {
                    out.put(k, if (isPw) "[REDACTED]" else redactText(v))
                } else {
                    out.put(k, redactUiJson(v))
                }
            }
        }
        else -> node
    }

    fun sanitizeLogcatCommand(lines: Int, tag: String, filter: String): String {
        val count = lines.coerceIn(1, 500)
        val cleanTag = tag.trim().takeIf { it.isNotEmpty() && SAFE_TAG_RE.matches(it) }
        val cleanFilter = filter.trim().takeIf { it.isNotEmpty() && SAFE_FILTER_RE.matches(it) }
        val base = StringBuilder("logcat -d -t ").append(count)
        if (cleanTag != null) {
            base.append(' ').append(cleanTag).append(":V *:S")
        } else if (cleanFilter != null) {
            base.append(" | grep -i -- '").append(cleanFilter.replace("'", "")).append("'")
        }
        return base.toString()
    }

    fun isGatedPhoneMethod(method: String): Boolean = method.trim().lowercase() in GATED_PHONE_METHODS

    private fun escapeShellText(text: String): String =
        text.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace(" ", "%s")
            .replace("'", "")

    private fun toPixelCoord(value: Double, normalized: Boolean, maxPx: Int): Int {
        val raw = if (normalized || (value in 0.0..1.0 && value != 0.0 && value != 1.0)) {
            value.coerceIn(0.0, 1.0) * maxPx
        } else {
            value.coerceIn(0.0, maxPx.toDouble())
        }
        return raw.toInt()
    }

    suspend fun handle(
        context: Context,
        method: String,
        path: String,
        query: Map<String, String>,
        readBody: () -> JSONObject,
        actions: TvCompanionActions,
        telegramApproved: Boolean,
    ): JSONObject? {
        val dm = context.resources.displayMetrics
        val width = dm.widthPixels.coerceAtLeast(1)
        val height = dm.heightPixels.coerceAtLeast(1)

        return when {
            method == "GET" && path == "/api/v1/ui/tree" -> {
                val maxNodes = query["max_nodes"]?.toIntOrNull()?.coerceIn(10, 200) ?: 80
                val svc = LauncherAccessibilityService.instance
                if (svc != null) {
                    val tree = AccessibilityRpcHelper.dumpCompactUiTree(svc, maxNodes)
                    val safe = (redactUiJson(tree) as? JSONObject) ?: tree
                    safe.put("ok", true).put("transport", "accessibility")
                } else {
                    val res = actions.runShell("uiautomator dump /dev/tty")
                    if (res.optBoolean("ok")) {
                        JSONObject()
                            .put("ok", true)
                            .put("transport", "local_adb")
                            .put("untrusted_content", true)
                            .put("xml", redactLogcat(res.optString("output").take(32_768)))
                    } else {
                        JSONObject().put("ok", false).put("error", res.optString("error", "UI tree unavailable"))
                    }
                }
            }

            method == "POST" && path == "/api/v1/ui/action" -> {
                val body = readBody()
                val action = body.optString("action").trim().lowercase()
                val params = body.optJSONObject("params") ?: body
                handleUiAction(action, params, width, height, actions)
            }

            method == "POST" && path == "/api/v1/remote/tap" -> {
                val body = readBody()
                val normalized = body.optBoolean("normalized", false)
                val x = body.optDouble("x", 0.5)
                val y = body.optDouble("y", 0.5)
                performTap(x, y, normalized, width, height, actions)
            }

            method == "POST" && path == "/api/v1/remote/swipe" -> {
                val body = readBody()
                val normalized = body.optBoolean("normalized", false)
                val x1 = body.optDouble("x1", 0.5)
                val y1 = body.optDouble("y1", 0.75)
                val x2 = body.optDouble("x2", 0.5)
                val y2 = body.optDouble("y2", 0.25)
                val durationMs = body.optLong("duration_ms", 260L).coerceIn(60L, 2000L)
                performSwipe(x1, y1, x2, y2, durationMs, normalized, width, height, actions)
            }

            (method == "GET" || method == "POST") && path == "/api/v1/logcat" -> {
                val body = if (method == "POST") readBody() else JSONObject()
                val lines = body.optInt("lines", query["lines"]?.toIntOrNull() ?: 120)
                val tag = body.optString("tag", query["tag"].orEmpty())
                val filter = body.optString("filter", query["filter"].orEmpty())
                val cmd = sanitizeLogcatCommand(lines, tag, filter)
                val res = actions.runShell(cmd)
                if (res.optBoolean("ok")) {
                    JSONObject()
                        .put("ok", true)
                        .put("lines", lines.coerceIn(1, 500))
                        .put("output", redactLogcat(res.optString("output")))
                } else {
                    res
                }
            }

            method == "GET" && path == "/api/v1/logs" -> {
                val limit = (query["limit"]?.toIntOrNull() ?: 100).coerceIn(1, 250)
                val levelParam = query["level"]?.trim()?.lowercase().orEmpty()
                val levelFilter = levelParam.takeIf { it.isNotEmpty() }?.let { raw ->
                    de.faserf.common.FaserfLogger.Level.entries.firstOrNull { it.label.equals(raw, ignoreCase = true) }
                }
                JSONObject()
                    .put("ok", true)
                    .put("min_level", de.faserf.common.FaserfLogger.minLevel.label)
                    .put("counts", de.faserf.common.FaserfLogger.countsJson())
                    .put("entries", JSONArray(de.faserf.common.FaserfLogger.snapshotJson(limit, levelFilter)))
            }

            method == "POST" && path == "/api/v1/logs/level" -> {
                val body = readBody()
                val rawLevel = body.optString("level").trim().lowercase()
                val target = de.faserf.common.FaserfLogger.Level.entries.firstOrNull {
                    it.label.equals(rawLevel, ignoreCase = true) && it != de.faserf.common.FaserfLogger.Level.SILENT
                }
                if (target == null) {
                    JSONObject().put("ok", false).put("error", "Invalid level '$rawLevel' (expected debug|info|warning|error|critical)")
                } else {
                    de.faserf.common.FaserfLogger.minLevel = target
                    JSONObject().put("ok", true).put("min_level", target.label)
                }
            }

            method == "POST" && path == "/api/v1/phone/rpc" -> {
                val body = readBody()
                val rpcMethod = body.optString("method").trim()
                val rpcParams = body.optJSONObject("params") ?: JSONObject()
                if (rpcMethod.isBlank()) {
                    JSONObject().put("ok", false).put("error", "Missing rpc method")
                } else if (isGatedPhoneMethod(rpcMethod) && !telegramApproved) {
                    JSONObject()
                        .put("ok", false)
                        .put("blocked", true)
                        .put("error", "Method '$rpcMethod' requires explicit telegram approval")
                } else {
                    val cfg = PhoneLinkConfigStore(context)
                    PhoneLinkRpcDispatcher.dispatch(context, rpcMethod, rpcParams, cfg)
                }
            }

            else -> null
        }
    }

    private suspend fun handleUiAction(
        action: String,
        params: JSONObject,
        width: Int,
        height: Int,
        actions: TvCompanionActions,
    ): JSONObject {
        val svc = LauncherAccessibilityService.instance
        return when (action) {
            "tap" -> performTap(
                params.optDouble("x", 0.5),
                params.optDouble("y", 0.5),
                params.optBoolean("normalized", false),
                width,
                height,
                actions,
            )
            "swipe" -> performSwipe(
                params.optDouble("x1", 0.5),
                params.optDouble("y1", 0.75),
                params.optDouble("x2", 0.5),
                params.optDouble("y2", 0.25),
                params.optLong("duration_ms", 260L).coerceIn(60L, 2000L),
                params.optBoolean("normalized", false),
                width,
                height,
                actions,
            )
            "scroll" -> {
                val dir = params.optString("direction", "down")
                if (svc != null && AccessibilityRpcHelper.performScroll(svc, dir)) {
                    JSONObject().put("ok", true).put("transport", "accessibility").put("direction", dir)
                } else {
                    performSwipe(0.5, 0.78, 0.5, 0.3, 220L, true, width, height, actions)
                }
            }
            "click", "long_click", "set_text", "type" -> {
                val selKey = params.optString("selector_key", "text")
                val selVal = params.optString("selector_value", params.optString("text"))
                val text = params.optString("value", params.optString("text"))
                if (action == "type" && selVal.isBlank()) {
                    actions.sendText(text)
                } else if (svc != null && AccessibilityRpcHelper.actOnNode(svc, selKey, selVal, action, text)) {
                    JSONObject().put("ok", true).put("transport", "accessibility").put("action", action)
                } else if (action in setOf("set_text", "type")) {
                    actions.runShell("input text \"${escapeShellText(text)}\"")
                        .put("transport", "local_adb")
                } else {
                    JSONObject().put("ok", false).put("error", "Node not found or accessibility inactive")
                }
            }
            "back", "home", "recents", "notifications", "quick_settings" -> {
                if (svc != null && svc.performGlobalKey(action)) {
                    JSONObject().put("ok", true).put("transport", "accessibility").put("action", action)
                } else {
                    actions.sendKey(action.uppercase())
                }
            }
            else -> JSONObject().put("ok", false).put("error", "Unsupported ui action: $action")
        }
    }

    private suspend fun performTap(
        x: Double,
        y: Double,
        normalized: Boolean,
        width: Int,
        height: Int,
        actions: TvCompanionActions,
    ): JSONObject {
        val svc = LauncherAccessibilityService.instance
        if (svc != null) {
            val xPct = if (normalized || (x in 0.0..1.0 && x != 0.0 && x != 1.0)) x else x / width
            val yPct = if (normalized || (y in 0.0..1.0 && y != 0.0 && y != 1.0)) y else y / height
            if (svc.performTap(xPct.toFloat(), yPct.toFloat())) {
                return JSONObject().put("ok", true).put("transport", "accessibility")
            }
        }
        val px = toPixelCoord(x, normalized, width)
        val py = toPixelCoord(y, normalized, height)
        return actions.runShell("input tap $px $py").put("transport", "local_adb").put("x", px).put("y", py)
    }

    private suspend fun performSwipe(
        x1: Double,
        y1: Double,
        x2: Double,
        y2: Double,
        durationMs: Long,
        normalized: Boolean,
        width: Int,
        height: Int,
        actions: TvCompanionActions,
    ): JSONObject {
        val svc = LauncherAccessibilityService.instance
        if (svc != null) {
            val nx1 = if (normalized || (x1 in 0.0..1.0 && x1 != 0.0 && x1 != 1.0)) x1 else x1 / width
            val ny1 = if (normalized || (y1 in 0.0..1.0 && y1 != 0.0 && y1 != 1.0)) y1 else y1 / height
            val nx2 = if (normalized || (x2 in 0.0..1.0 && x2 != 0.0 && x2 != 1.0)) x2 else x2 / width
            val ny2 = if (normalized || (y2 in 0.0..1.0 && y2 != 0.0 && y2 != 1.0)) y2 else y2 / height
            if (AccessibilityRpcHelper.performSwipePct(svc, nx1, ny1, nx2, ny2, durationMs)) {
                return JSONObject().put("ok", true).put("transport", "accessibility")
            }
        }
        val px1 = toPixelCoord(x1, normalized, width)
        val py1 = toPixelCoord(y1, normalized, height)
        val px2 = toPixelCoord(x2, normalized, width)
        val py2 = toPixelCoord(y2, normalized, height)
        return actions.runShell("input swipe $px1 $py1 $px2 $py2 $durationMs").put("transport", "local_adb")
    }
}
