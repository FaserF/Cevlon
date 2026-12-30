package app.flick.tv.home

import de.faserf.ecosystem.ha.HaLiveEntity
import java.util.Locale

/**
 * Pure filtering and sorting engine for Home Assistant entities across TV, Phone & Search:
 *  - Auto-hides noisy system/router/adaptive-lighting/infra/unavailable entities unless explicitly pinned/shown
 *  - Strictly hides HA registry excluded entities (`hidden_by`, `disabled_by`, `restored`, `config`/`diagnostic`)
 *  - Applies optional `ha_synced_entities` allowlist for a clean curated TV view
 *  - Hides `ha_hidden_entities` and `ha_excluded_patterns` (* / ? globs) by default
 *  - Sorts `ha_pinned_entities` always to the top
 */
internal object HaEntityFilter {
    private val noisyPatterns = listOf(
        "physical_radio",
        "ssid",
        "adaptive_lighting",
        "adaptive lighting",
        "infisical",
        "_sync",
        "_watchdog",
        "_wan",
        "_wps",
        "port_forward",
        "_identify",
        "_segment_",
        "eth0",
        "eth1",
        "_route_",
        "internetzugang",
        "internetzugriff",
    )

    private val technicalSwitchTokens = setOf(
        "infisical",
        "bitwarden",
        "vaultwarden",
        "update",
        "auto_update",
        "pre_release",
        "pre-release",
        "firmware",
        "reboot",
        "restart",
        "backup",
        "sync",
        "debug",
        "telemetry",
        "diagnostic",
        "watchdog",
        "heartbeat",
        "healthcheck",
        "docker",
        "container",
        "addon",
        "add-on",
        "supervisor",
        "hassio",
        "permit_join",
        "identify",
        "child_lock",
        "led_indicator",
        "beta",
        "webhook",
        "api_token",
    )

    private val technicalPathMarkers = listOf(":/", "prod:", "staging:", "dev:")
    private val tokenSplit = Regex("[^a-z0-9äöüß_]+")
    private val excludedCategories = setOf("config", "diagnostic")

    fun parseCsv(raw: String): Set<String> = raw
        .split(',', '\n', ';')
        .map { it.trim().lowercase(Locale.ROOT) }
        .filter { it.isNotBlank() }
        .toSet()

    fun matchesAnyPattern(entityId: String, patterns: Collection<String>): Boolean {
        if (patterns.isEmpty()) return false
        val target = entityId.trim().lowercase(Locale.ROOT)
        return patterns.any { rawPat ->
            val pat = rawPat.trim().lowercase(Locale.ROOT)
            when {
                pat.isEmpty() -> false
                '*' !in pat && '?' !in pat -> target == pat
                else -> globToRegex(pat).matches(target)
            }
        }
    }

    private fun globToRegex(glob: String): Regex {
        val sb = StringBuilder("^")
        for (ch in glob) {
            when (ch) {
                '*' -> sb.append(".*")
                '?' -> sb.append('.')
                else -> if (ch in "\\.^$|+()[]{}") sb.append('\\').append(ch) else sb.append(ch)
            }
        }
        sb.append('$')
        return Regex(sb.toString())
    }

    fun isAutoNoisy(
        entityId: String,
        state: String,
        name: String = "",
        domain: String = entityId.substringBefore('.'),
    ): Boolean {
        val lowerState = state.lowercase(Locale.ROOT)
        if (lowerState == "unavailable" || lowerState == "unknown") return true
        val lowerId = entityId.lowercase(Locale.ROOT)
        val lowerName = name.lowercase(Locale.ROOT)
        if (noisyPatterns.any { it in lowerId || (lowerName.isNotEmpty() && it in lowerName) }) return true
        if (domain.equals("switch", ignoreCase = true)) {
            if (lowerName.isNotEmpty() && technicalPathMarkers.any { it in lowerName }) return true
            val combined = "$lowerName $lowerId"
            val parts = tokenSplit.split(combined)
            val isTech = technicalSwitchTokens.any { token ->
                if ('_' in token || '-' in token) {
                    combined.contains(token)
                } else {
                    parts.any { part -> part == token || (part.contains('_') && token in part.split('_')) }
                }
            }
            if (isTech) return true
        }
        return false
    }

    fun isRegistryExcluded(entity: HaLiveEntity): Boolean =
        entity.hiddenBy.isNotBlank() ||
            entity.disabledBy.isNotBlank() ||
            entity.restored ||
            entity.entityCategory.lowercase(Locale.ROOT) in excludedCategories

    fun <T> curate(
        items: List<T>,
        entityIdOf: (T) -> String,
        stateOf: (T) -> String,
        syncedCsv: String,
        pinnedCsv: String,
        hiddenCsv: String,
        showHidden: Boolean,
        ignoreSyncedAllowlist: Boolean = false,
        onlyHidden: Boolean = false,
        excludedPatternsCsv: String = "",
        isHaHiddenOf: (T) -> Boolean = { false },
        nameOf: (T) -> String = { "" },
        domainOf: (T) -> String = { entityIdOf(it).substringBefore('.') },
        entityCategoryOf: (T) -> String = { "" },
        isHaDisabledOf: (T) -> Boolean = { false },
        isRestoredOf: (T) -> Boolean = { false },
    ): List<T> {
        val synced = parseCsv(syncedCsv)
        val pinned = parseCsv(pinnedCsv)
        val hidden = parseCsv(hiddenCsv)
        val excludedPatterns = parseCsv(excludedPatternsCsv)

        return items.filter { item ->
            val id = entityIdOf(item).lowercase(Locale.ROOT)
            val st = stateOf(item)
            val isRegistryHidden = isHaHiddenOf(item) ||
                isHaDisabledOf(item) ||
                isRestoredOf(item) ||
                entityCategoryOf(item).lowercase(Locale.ROOT) in excludedCategories
            val isHidden = id in hidden || isRegistryHidden || matchesAnyPattern(id, excludedPatterns)
            val isPinned = id in pinned
            if (onlyHidden) return@filter isHidden
            if (isHidden && !showHidden) return@filter false
            if (isPinned) return@filter true
            if (isAutoNoisy(id, st, nameOf(item), domainOf(item)) && !showHidden) return@filter false
            if (!ignoreSyncedAllowlist && synced.isNotEmpty() && id !in synced) return@filter false
            true
        }.sortedWith(
            compareByDescending<T> { entityIdOf(it).lowercase(Locale.ROOT) in pinned }
                .thenBy { entityIdOf(it).lowercase(Locale.ROOT) },
        )
    }

    fun curateLive(
        items: List<HaLiveEntity>,
        syncedCsv: String = "",
        pinnedCsv: String = "",
        hiddenCsv: String = "",
        showHidden: Boolean = false,
        ignoreSyncedAllowlist: Boolean = false,
        onlyHidden: Boolean = false,
        excludedPatternsCsv: String = "",
    ): List<HaLiveEntity> = curate(
        items = items,
        entityIdOf = { it.entityId },
        stateOf = { it.state },
        syncedCsv = syncedCsv,
        pinnedCsv = pinnedCsv,
        hiddenCsv = hiddenCsv,
        showHidden = showHidden,
        ignoreSyncedAllowlist = ignoreSyncedAllowlist,
        onlyHidden = onlyHidden,
        excludedPatternsCsv = excludedPatternsCsv,
        isHaHiddenOf = { it.hiddenBy.isNotBlank() },
        nameOf = { it.name },
        domainOf = { it.domain },
        entityCategoryOf = { it.entityCategory },
        isHaDisabledOf = { it.disabledBy.isNotBlank() },
        isRestoredOf = { it.restored },
    )

    fun toggleCsvEntry(rawCsv: String, entityId: String): String {
        val target = entityId.trim()
        val list = rawCsv.split(',', '\n', ';').map { it.trim() }.filter { it.isNotBlank() }.toMutableList()
        val existingIdx = list.indexOfFirst { it.equals(target, ignoreCase = true) }
        if (existingIdx >= 0) list.removeAt(existingIdx) else list.add(target)
        return list.joinToString(",")
    }
}
