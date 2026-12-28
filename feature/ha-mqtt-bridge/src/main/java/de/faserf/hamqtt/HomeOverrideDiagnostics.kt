// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context

/** Lightweight SharedPreferences-backed diagnostics store for stock-launcher redirects. */
internal object HomeOverrideDiagnostics {
    private const val PREFS_NAME = "faserf_default_home_prefs"
    private const val KEY_LAST_REDIRECT_PKG = "last_redirect_pkg"
    private const val KEY_LAST_REDIRECT_CLASS = "last_redirect_class"
    private const val KEY_LAST_REDIRECT_AT = "last_redirect_at_ms"
    private const val KEY_TOTAL_REDIRECT_COUNT = "total_redirect_count"

    @Volatile
    private var lastRedirectRecord: HomeRedirectRecord? = null

    @Volatile
    private var totalRedirectCount: Int = 0

    fun record(context: Context, pkg: String, cls: String, nowMs: Long) {
        lastRedirectRecord = HomeRedirectRecord(pkg, cls, nowMs)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val nextCount = maxOf(totalRedirectCount, prefs.getInt(KEY_TOTAL_REDIRECT_COUNT, 0)) + 1
        totalRedirectCount = nextCount
        prefs.edit()
            .putString(KEY_LAST_REDIRECT_PKG, pkg)
            .putString(KEY_LAST_REDIRECT_CLASS, cls)
            .putLong(KEY_LAST_REDIRECT_AT, nowMs)
            .putInt(KEY_TOTAL_REDIRECT_COUNT, nextCount)
            .apply()
    }

    fun summary(context: Context? = null, nowMs: Long = System.currentTimeMillis()): String {
        val prefs = context?.applicationContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rec = lastRedirectRecord ?: prefs?.let { p ->
            val pkg = p.getString(KEY_LAST_REDIRECT_PKG, "").orEmpty()
            val at = p.getLong(KEY_LAST_REDIRECT_AT, 0L)
            if (pkg.isBlank() || at <= 0L) null
            else HomeRedirectRecord(pkg, p.getString(KEY_LAST_REDIRECT_CLASS, "").orEmpty(), at)
        }
        val count = maxOf(totalRedirectCount, prefs?.getInt(KEY_TOTAL_REDIRECT_COUNT, 0) ?: 0)
        if (rec == null) return "No unexpected redirects recorded"
        val agoSec = ((nowMs - rec.timestampMs) / 1_000L).coerceAtLeast(0L)
        val agoText = when {
            agoSec < 60L -> "${agoSec}s ago"
            agoSec < 3_600L -> "${agoSec / 60L}m ago"
            else -> "${agoSec / 3_600L}h ago"
        }
        val shortCls = rec.className.substringAfterLast('.').ifBlank { rec.className }
        return "$count total · last: ${rec.packageName}/$shortCls ($agoText)"
    }
}
