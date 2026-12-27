// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.companion

import android.content.Context
import android.util.Base64
import de.faserf.hamqtt.AccessibilityRpcHelper
import de.faserf.hamqtt.LauncherAccessibilityService
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Autonomous Virtual Android & CI E2E QA endpoints for the Cevlon Companion server:
 * - POST /api/v1/qa/wait_for_node   (Poll Accessibility UI tree until selector matches)
 * - POST /api/v1/qa/crash_check     (Check crashes/ANRs/dropbox + bounded error logcat)
 * - POST /api/v1/qa/launch_intent   (Launch component/action/URI via `am start -W`, parse TotalTime)
 * - POST /api/v1/qa/app_reset       (Clear app data via `pm clear`, refusing protected packages)
 * - POST /api/v1/qa/app_permissions (Grant/revoke runtime permissions or appops)
 * - POST /api/v1/qa/screen_record   (Bounded MP4 screenrecord or multi-frame PNG burst)
 * - GET/POST /api/v1/qa/perf_profile (meminfo PSS, gfxinfo jank %, device vitals)
 */
object TvCompanionQaRoutes {
    private val SAFE_PKG_RE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    private val SAFE_COMP_RE = Regex("^[A-Za-z0-9_./$-]{3,160}$")
    private val SAFE_ACTION_RE = Regex("^[A-Za-z0-9_.]{3,120}$")
    private val SAFE_PERM_RE = Regex("^[A-Za-z0-9_.]{3,120}$")
    private val SAFE_URI_RE = Regex("^[A-Za-z][A-Za-z0-9+.-]*://[A-Za-z0-9._~:/?#\\[\\]@!$&'()*+,;=%-]{1,300}$")
    private val TOTAL_TIME_RE = Regex("TotalTime:\\s*(\\d+)")
    private val TOTAL_PSS_RE = Regex("TOTAL\\s+PSS:\\s*(\\d+)|TOTAL\\s+(\\d+)")
    private val TOTAL_FRAMES_RE = Regex("Total frames rendered:\\s*(\\d+)")
    private val JANKY_FRAMES_RE = Regex("Janky frames:\\s*(\\d+)\\s*\\(([0-9.]+)%\\)")

    private val PROTECTED_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.tv.settings",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "de.fabiseitz.launcher",
        "de.fabiseitz.hermeslink",
        "de.fabiseitz.hermeslink.tv",
    )

    fun isProtectedPackage(pkg: String): Boolean = pkg.trim().lowercase() in PROTECTED_PACKAGES

    fun buildLaunchIntentCommand(
        component: String,
        action: String,
        dataUri: String,
        pkg: String,
    ): String? {
        val parts = mutableListOf("am", "start", "-W")
        val cleanComp = component.trim()
        val cleanAct = action.trim()
        val cleanUri = dataUri.trim()
        val cleanPkg = pkg.trim()
        if (cleanComp.isEmpty() && cleanAct.isEmpty() && cleanUri.isEmpty() && cleanPkg.isEmpty()) return null
        if (cleanAct.isNotEmpty()) {
            if (!SAFE_ACTION_RE.matches(cleanAct)) return null
            parts += listOf("-a", cleanAct)
        }
        if (cleanUri.isNotEmpty()) {
            if (!SAFE_URI_RE.matches(cleanUri)) return null
            parts += listOf("-d", "'${cleanUri.replace("'", "")}'")
        }
        if (cleanComp.isNotEmpty()) {
            if (!SAFE_COMP_RE.matches(cleanComp)) return null
            parts += listOf("-n", cleanComp)
        } else if (cleanPkg.isNotEmpty()) {
            if (!SAFE_PKG_RE.matches(cleanPkg)) return null
            parts += listOf("-p", cleanPkg)
        }
        return parts.joinToString(" ")
    }

    fun parseTotalTimeMs(amOutput: String): Int? =
        TOTAL_TIME_RE.find(amOutput)?.groupValues?.getOrNull(1)?.toIntOrNull()

    fun parsePerfStats(meminfo: String, gfxinfo: String): JSONObject {
        val pssMatch = TOTAL_PSS_RE.find(meminfo)
        val pssKb = pssMatch?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toIntOrNull() ?: 0
        val totalFrames = TOTAL_FRAMES_RE.find(gfxinfo)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val jankMatch = JANKY_FRAMES_RE.find(gfxinfo)
        val jankyFrames = jankMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val jankPct = jankMatch?.groupValues?.getOrNull(2)?.toDoubleOrNull() ?: 0.0
        return JSONObject()
            .put("pss_mb", Math.round((pssKb / 1024.0) * 100.0) / 100.0)
            .put("total_frames", totalFrames)
            .put("janky_frames", jankyFrames)
            .put("janky_pct", jankPct)
    }

    fun findMatchingNode(tree: JSONObject, selectorKey: String, selectorValue: String): JSONObject? {
        val needle = selectorValue.trim()
        if (needle.isEmpty()) return null
        val key = when (selectorKey.lowercase()) {
            "res_id", "resource_id" -> "res_id"
            "desc", "content_desc" -> "desc"
            else -> "text"
        }
        val nodes = tree.optJSONArray("nodes") ?: return null
        for (i in 0 until nodes.length()) {
            val node = nodes.optJSONObject(i) ?: continue
            if (node.optString(key).contains(needle, ignoreCase = true)) return node
        }
        return null
    }

    fun buildPermissionCommand(action: String, pkg: String, perm: String): String? {
        val cleanPkg = pkg.trim()
        val cleanPerm = perm.trim()
        if (!SAFE_PKG_RE.matches(cleanPkg) || !SAFE_PERM_RE.matches(cleanPerm)) return null
        return when (action.trim().lowercase()) {
            "grant" -> "pm grant $cleanPkg $cleanPerm"
            "revoke" -> "pm revoke $cleanPkg $cleanPerm"
            "appops_allow" -> "appops set $cleanPkg $cleanPerm allow"
            "appops_deny" -> "appops set $cleanPkg $cleanPerm deny"
            else -> null
        }
    }

    suspend fun handle(
        context: Context,
        method: String,
        path: String,
        query: Map<String, String>,
        readBody: () -> JSONObject,
        actions: TvCompanionActions,
    ): JSONObject? = when {
        method == "POST" && path == "/api/v1/qa/wait_for_node" -> waitForNode(readBody(), actions)
        method == "POST" && path == "/api/v1/qa/crash_check" -> crashCheck(readBody(), actions)
        method == "POST" && path == "/api/v1/qa/launch_intent" -> launchIntent(readBody(), actions)
        method == "POST" && path == "/api/v1/qa/app_reset" -> appReset(readBody(), actions)
        method == "POST" && path == "/api/v1/qa/app_permissions" -> appPermissions(readBody(), actions)
        method == "POST" && path == "/api/v1/qa/screen_record" -> screenRecord(readBody(), actions)
        (method == "GET" || method == "POST") && path == "/api/v1/qa/perf_profile" -> {
            val pkg = if (method == "POST") readBody().optString("package") else query["package"].orEmpty()
            perfProfile(pkg, actions)
        }
        else -> null
    }

    private suspend fun waitForNode(body: JSONObject, actions: TvCompanionActions): JSONObject {
        val selKey = body.optString("selector_key", "text")
        val selVal = body.optString("selector_value", body.optString("text"))
        val timeoutMs = body.optLong("timeout_ms", 5000L).coerceIn(500L, 30_000L)
        val intervalMs = body.optLong("interval_ms", 250L).coerceIn(100L, 2000L)
        val maxNodes = body.optInt("max_nodes", 120).coerceIn(20, 200)
        if (selVal.isBlank()) return JSONObject().put("ok", false).put("error", "Missing selector_value")

        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start <= timeoutMs) {
            val svc = LauncherAccessibilityService.instance
            if (svc != null) {
                val tree = (TvCompanionExtendedRoutes.redactUiJson(AccessibilityRpcHelper.dumpCompactUiTree(svc, maxNodes)) as? JSONObject) ?: JSONObject()
                val match = findMatchingNode(tree, selKey, selVal)
                if (match != null) {
                    return JSONObject()
                        .put("ok", true)
                        .put("found", true)
                        .put("transport", "accessibility")
                        .put("elapsed_ms", System.currentTimeMillis() - start)
                        .put("node", match)
                }
            } else {
                val res = actions.runShell("uiautomator dump /dev/tty")
                if (res.optBoolean("ok") && res.optString("output").contains(selVal, ignoreCase = true)) {
                    return JSONObject()
                        .put("ok", true)
                        .put("found", true)
                        .put("transport", "local_adb")
                        .put("elapsed_ms", System.currentTimeMillis() - start)
                }
            }
            delay(intervalMs)
        }
        return JSONObject()
            .put("ok", true)
            .put("found", false)
            .put("elapsed_ms", System.currentTimeMillis() - start)
            .put("selector_key", selKey)
            .put("selector_value", selVal)
    }

    private suspend fun crashCheck(body: JSONObject, actions: TvCompanionActions): JSONObject {
        val clearLogcat = body.optBoolean("clear_logcat", false)
        val exitInfo = actions.runShell("dumpsys activity exit-info | grep -E \"process=|reason=|status=\" | head -n 40").optString("output").take(8192)
        val lastAnr = actions.runShell("dumpsys activity lastanr | head -n 30").optString("output").take(4096)
        val dropbox = actions.runShell("dumpsys dropbox --print SYSTEM_APP_CRASH | tail -n 60").optString("output").take(8192)
        val errLog = actions.runShell("logcat -d -t 80 *:E").optString("output").take(12_288)
        if (clearLogcat) actions.runShell("logcat -c")
        val crashes = buildString {
            if (exitInfo.isNotBlank()) append(exitInfo.trim()).append('\n')
            if (lastAnr.isNotBlank() && !lastAnr.contains("no ANR has occurred")) {
                append("--- ANR ---\n").append(lastAnr.trim())
            }
        }.trim()
        val hasCrash =
            exitInfo.contains("APP CRASH") ||
                exitInfo.contains("ANR") ||
                (lastAnr.isNotBlank() && !lastAnr.contains("no ANR has occurred")) ||
                dropbox.contains("Process:") ||
                errLog.contains("FATAL EXCEPTION")
        return JSONObject()
            .put("ok", true)
            .put("has_crash", hasCrash)
            .put("crashes", TvCompanionExtendedRoutes.redactLogcat(crashes))
            .put("dropbox", TvCompanionExtendedRoutes.redactLogcat(dropbox))
            .put("error_logcat", TvCompanionExtendedRoutes.redactLogcat(errLog))
    }

    private suspend fun launchIntent(body: JSONObject, actions: TvCompanionActions): JSONObject {
        val cmd = buildLaunchIntentCommand(
            body.optString("component"),
            body.optString("action"),
            body.optString("uri"),
            body.optString("package"),
        ) ?: return JSONObject().put("ok", false).put("error", "Invalid or empty intent arguments")
        val res = actions.runShell(cmd)
        val out = res.optString("output")
        return res.put("command", cmd).apply {
            parseTotalTimeMs(out)?.let { put("total_time_ms", it) }
        }
    }

    private suspend fun appReset(body: JSONObject, actions: TvCompanionActions): JSONObject {
        val pkg = body.optString("package").trim()
        if (!SAFE_PKG_RE.matches(pkg)) return JSONObject().put("ok", false).put("error", "Invalid package")
        if (isProtectedPackage(pkg)) return JSONObject().put("ok", false).put("blocked", true).put("error", "Protected package")
        return actions.runShell("pm clear $pkg").put("package", pkg)
    }

    private suspend fun appPermissions(body: JSONObject, actions: TvCompanionActions): JSONObject {
        val cmd = buildPermissionCommand(
            body.optString("action", "grant"),
            body.optString("package"),
            body.optString("permission"),
        ) ?: return JSONObject().put("ok", false).put("error", "Invalid permission arguments")
        return actions.runShell(cmd).put("command", cmd)
    }

    private suspend fun screenRecord(body: JSONObject, actions: TvCompanionActions): JSONObject {
        val mode = body.optString("mode", "burst").lowercase()
        if (mode == "mp4" || mode == "video") {
            val sec = body.optInt("seconds", 5).coerceIn(1, 15)
            val tmpPath = "/data/local/tmp/cevlon_qa_rec.mp4"
            actions.runShell("rm -f $tmpPath && screenrecord --time-limit $sec $tmpPath")
            val b64Res = actions.runShell("base64 -w 0 $tmpPath; rm -f $tmpPath")
            val b64 = b64Res.optString("output").trim()
            if (b64.isNotEmpty()) {
                return JSONObject()
                    .put("ok", true)
                    .put("mode", "mp4")
                    .put("seconds", sec)
                    .put("mime_type", "video/mp4")
                    .put("data_base64", b64)
            }
        }
        val frameCount = body.optInt("frames", 3).coerceIn(2, 6)
        val intervalMs = body.optLong("interval_ms", 500L).coerceIn(250L, 2000L)
        val frames = JSONArray()
        repeat(frameCount) { idx ->
            val shot = actions.captureScreenshotPng()
            if (shot.isSuccess) {
                frames.put(Base64.encodeToString(shot.getOrThrow(), Base64.NO_WRAP))
            }
            if (idx < frameCount - 1) delay(intervalMs)
        }
        return JSONObject()
            .put("ok", frames.length() > 0)
            .put("mode", "burst")
            .put("mime_type", "image/png")
            .put("count", frames.length())
            .put("frames_base64", frames)
    }

    private suspend fun perfProfile(pkgRaw: String, actions: TvCompanionActions): JSONObject {
        val pkg = pkgRaw.trim()
        val memOut = if (pkg.isNotEmpty() && SAFE_PKG_RE.matches(pkg)) {
            actions.runShell("dumpsys meminfo $pkg | head -n 45").optString("output")
        } else {
            ""
        }
        val gfxOut = if (pkg.isNotEmpty() && SAFE_PKG_RE.matches(pkg)) {
            actions.runShell("dumpsys gfxinfo $pkg | head -n 30").optString("output")
        } else {
            ""
        }
        val stats = parsePerfStats(memOut, gfxOut)
        return JSONObject()
            .put("ok", true)
            .put("package", pkg)
            .put("stats", stats)
            .put("vitals", actions.getVitalsJson())
    }
}
