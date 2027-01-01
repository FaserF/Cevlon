// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Always-on TV privacy & alert-quality gate:
 * 1) Never show bank/finance data on the TV.
 * 2) Never show window-contact alerts on the TV (and avoid substring "windows" false positives).
 * 3) Enrich Oracle VM / SABnzbd problem warnings with correlated HA sibling sensor telemetry.
 */
internal object HermesTvDreamPrivacy {
    private val FINANCE_TOPICS = setOf(
        "finance", "banking", "bank", "money", "payment", "payments", "wallet", "crypto",
        "depot", "portfolio", "moneymanager", "trade_republic", "traderepublic", "finanz",
        "finanzen", "konto", "rechnung", "budget", "transaction", "transactions",
        "transaktion", "transaktionen", "steuer", "tax", "salary", "gehalt", "payday",
    )
    private val FINANCE_ENTITY_TOKENS = listOf(
        "finance_hub", "finance_banking_hub", "wealth_portfolio_hub", "moneymanager",
        "trade_republic", "traderepublic", "kundenkonto", "letzte_rechnung", "sparkasse",
        "volksbank", "raiffeisenbank", "commerzbank", "postbank", "dkb", "revolut", "n26",
        "ing_diba", "consorsbank", "comdirect", "scalable_capital", "paypal", "klarna",
        "kreditkarte", "girokonto", "giro", "visa", "mastercard", "amex",
    )
    private val IBAN_RE = Regex("""\b[A-Z]{2}\d{2}(?:\s?[A-Z0-9]{4}){2,7}(?:\s?[A-Z0-9]{1,4})?\b""")
    private val FINANCE_TEXT_RE = Regex(
        """\b(?:iban|bic|swift|sepa|giro(?:konto)?|tagesgeld|festgeld|sparkasse|volksbank|raiffeisenbank|commerzbank|deutsche\s+bank|postbank|dkb|n26|revolut|ing-?diba|consorsbank|comdirect|trade\s?republic|scalable\s?capital|moneymanager|paypal|klarna|visa|mastercard|amex|kreditkarte|ec-?karte|debitkarte|bankkarte|kontostand|saldo|depotwert|depot|aktien?|etfs?|dividende|umsatz|umsätze|umsaetze|abbuchung|lastschrift|überweisung|ueberweisung|gutschrift|einzahlung|auszahlung|gehalt|lohnabrechnung|kontoauszug|bankdaten|bankverbindung|banktermin|bankkonto|bank\s+account|credit\s+card|bank\s+transfer|tan-?code|finanz\w*|bank(?:ing|en|s)?|payment|transaction|transaktion)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val CURRENCY_TX_RE = Regex(
        """(?:€|\beur\b|\busd\b|\$).{0,24}\b(?:abgebucht|eingegangen|bezahlt|umsatz|saldo|kontostand|restbudget|überwiesen|ueberwiesen|transaction|spent|received|charged|paid|balance)\b|\b(?:abgebucht|eingegangen|bezahlt|umsatz|saldo|kontostand|restbudget|überwiesen|ueberwiesen|transaction|spent|received|charged|paid|balance)\b.{0,24}(?:€|\beur\b|\busd\b|\$)""",
        RegexOption.IGNORE_CASE,
    )
    private val WINDOW_ALERT_RE = Regex(
        """\b(?:fenster\s+offen|window\s+open|fensterkontakt|window\s+contact|lüftung\s+aktiv|lueftung\s+aktiv|offenes?\s+fenster|open\s+window)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val WINDOW_WORD_RE = Regex("""\b(?:window|fenster)\b""", RegexOption.IGNORE_CASE)
    private val TRIVIAL_STATES = setOf("unavailable", "unknown", "none", "null", "")

    fun isSensitiveFinanceText(vararg parts: String, entityId: String = "", topic: String = "", badge: String = ""): Boolean {
        for (meta in listOf(topic, badge)) {
            val low = meta.trim().lowercase(Locale.ROOT)
            if (low.isNotBlank() && (low in FINANCE_TOPICS || FINANCE_TOPICS.any { it.length >= 4 && low.contains(it) })) {
                return true
            }
        }
        val eidLow = entityId.trim().lowercase(Locale.ROOT)
        if (eidLow.isNotBlank() && FINANCE_ENTITY_TOKENS.any { eidLow.contains(it) }) return true
        val joined = parts.filter { it.isNotBlank() }.joinToString(" ").trim()
        if (joined.isBlank()) return false
        if (IBAN_RE.containsMatchIn(joined.uppercase(Locale.ROOT))) return true
        if (FINANCE_TEXT_RE.containsMatchIn(joined)) return true
        return CURRENCY_TX_RE.containsMatchIn(joined)
    }

    fun isSensitiveFinanceJson(obj: JSONObject): Boolean = isSensitiveFinanceText(
        obj.optString("id"),
        obj.optString("replace_tag"),
        obj.optString("title"),
        obj.optString("message"),
        obj.optString("subtitle"),
        obj.optString("detail"),
        obj.optString("summary_1l"),
        obj.optString("privacy_redacted_summary"),
        obj.optString("url"),
        obj.optString("qr_url"),
        entityId = obj.optString("entity_id"),
        topic = obj.optString("topic"),
        badge = obj.optString("badge").ifBlank { obj.optString("category") },
    )

    fun isWindowContactAlert(title: String, detail: String = "", entityId: String = "", deviceClass: String = ""): Boolean {
        if (deviceClass.equals("window", ignoreCase = true)) return true
        val joined = "$title $detail".trim()
        if (joined.isNotBlank() && WINDOW_ALERT_RE.containsMatchIn(joined)) return true
        val titleNorm = title.trim().replace('_', ' ')
        if (titleNorm.isNotBlank() && WINDOW_WORD_RE.containsMatchIn(titleNorm)) return true
        val eidNorm = entityId.trim().replace('_', ' ')
        return eidNorm.isNotBlank() && WINDOW_WORD_RE.containsMatchIn(eidNorm)
    }

    fun isBlockedOnTvCard(category: String, title: String, subtitle: String, entityId: String = ""): Boolean {
        if (isSensitiveFinanceText(title, subtitle, entityId = entityId, badge = category)) return true
        return isWindowContactAlert(title, subtitle, entityId = entityId)
    }

    fun enrichOracleWarningDetail(
        haStatesArr: JSONArray?,
        german: Boolean,
        baseDetail: String = "",
    ): Pair<String, Boolean> {
        if (haStatesArr == null || haStatesArr.length() == 0) return baseDetail to false
        var hasSabnzbd = false
        var status = ""
        var diskFree: Double? = null
        var diskUnit = "GB"
        var diskTotal: Double? = null
        var diskUsedPct: Double? = null
        var ramUsedPct: Double? = null
        var ramFreeGb: Double? = null
        var cpuLoadPct: Double? = null
        var queueCount = 0
        var queueSize: Double? = null
        var queueUnit = "MB"
        var diag = ""
        var backoff = ""
        var serverStatus = ""
        var tosFailed = false

        for (i in 0 until haStatesArr.length()) {
            val o = haStatesArr.optJSONObject(i) ?: continue
            val eid = o.optString("entity_id").lowercase(Locale.ROOT)
            if (!eid.contains("oracle_vm_")) continue
            val state = o.optString("state").trim()
            val sLow = state.lowercase(Locale.ROOT)
            if (sLow in TRIVIAL_STATES && !eid.endsWith("_tos_healthy")) continue
            val attrs = o.optJSONObject("attributes")
            val unit = attrs?.optString("unit_of_measurement").orEmpty().trim()
            val num = state.replace(',', '.').toDoubleOrNull()

            when {
                "warteschlange" in eid || "queue" in eid -> {
                    hasSabnzbd = true
                    if (num != null && num > 0.0) {
                        if ("anzahl" in eid || "count" in eid) queueCount = num.toInt()
                        else { queueSize = num; queueUnit = unit.ifBlank { "MB" } }
                    }
                }
                "freier_speicherplatz" in eid || "free_space" in eid || "disk_free" in eid -> {
                    hasSabnzbd = true
                    if (num != null) { diskFree = num; diskUnit = unit.ifBlank { "GB" } }
                }
                "speicherplatz_frei" in eid && diskFree == null -> if (num != null) { diskFree = num; diskUnit = unit.ifBlank { "GB" } }
                "festplattenplatz_insgesamt" in eid || "speicherplatz_gesamt" in eid -> if (num != null) diskTotal = num
                "speicherplatz_auslastung" in eid -> if (num != null) diskUsedPct = num
                "arbeitsspeicher_auslastung" in eid -> if (num != null) ramUsedPct = num
                "arbeitsspeicher_frei" in eid -> if (num != null) ramFreeGb = num
                "server_status" in eid && sLow !in setOf("ok", "unknown", "unavailable") -> serverStatus = state
                eid.endsWith("_status") && "server_status" !in eid -> status = state
                "last_failure_diagnosis" in eid && sLow !in TRIVIAL_STATES -> diag = state.take(90)
                "backoff_state" in eid && sLow !in setOf("active", "ok", "none", "idle", "unknown", "unavailable") -> backoff = state
                eid.endsWith("_tos_healthy") && sLow == "off" -> tosFailed = true
                "active_agents" in eid && attrs != null -> {
                    attrs.optDouble("cpu_load_pct", Double.NaN).takeIf { it.isFinite() }?.let { cpuLoadPct = it }
                    if (ramUsedPct == null) attrs.optDouble("ram_used_pct", Double.NaN).takeIf { it.isFinite() }?.let { ramUsedPct = it }
                    if (diskFree == null) attrs.optDouble("disk_free_gb", Double.NaN).takeIf { it.isFinite() }?.let { diskFree = it }
                }
            }
        }

        val fmt: (Double, Int) -> String = { v, d ->
            if (d <= 0) Math.round(v).toString()
            else String.format(if (german) Locale.GERMANY else Locale.US, "%.${d}f", v).trimEnd('0').trimEnd(',', '.')
        }
        val parts = buildList {
            if (diag.isNotBlank()) add(diag)
            if (tosFailed) add(if (german) "ToS-Check fehlgeschlagen" else "ToS check failed")
            if (backoff.isNotBlank()) add("Backoff: $backoff")
            if (serverStatus.isNotBlank()) add("Server: $serverStatus")
            if (queueCount > 0 || (queueSize ?: 0.0) > 0.0) {
                val q = if (queueCount > 0) "$queueCount Jobs" else "${fmt(queueSize ?: 0.0, 1)} $queueUnit"
                add(if (german) "Warteschlange: $q" else "Queue: $q")
            }
            diskFree?.let { df ->
                val dt = diskTotal
                if (dt != null && dt > 0.0) {
                    val pct = Math.round(diskUsedPct ?: ((1.0 - df / dt) * 100.0))
                    add(if (german) "Speicher ${fmt(df, 1)}/${fmt(dt, 0)} $diskUnit frei ($pct%)" else "Disk ${fmt(df, 1)}/${fmt(dt, 0)} $diskUnit free ($pct%)")
                } else {
                    add(if (german) "Freier Speicher: ${fmt(df, 2)} $diskUnit" else "Free disk: ${fmt(df, 2)} $diskUnit")
                }
            }
            ramUsedPct?.takeIf { it >= 60.0 }?.let { rp ->
                val rf = ramFreeGb?.let { " (${fmt(it, 1)} GB ${if (german) "frei" else "free"})" }.orEmpty()
                add("RAM ${Math.round(rp)}%$rf")
            }
            cpuLoadPct?.takeIf { it >= 80.0 }?.let { add("CPU ${Math.round(it)}%") }
            if (status.isNotBlank()) add("Status: $status")
        }
        val merged = if (parts.isNotEmpty()) parts.take(5).joinToString(" · ") else baseDetail
        return merged to hasSabnzbd
    }
}
