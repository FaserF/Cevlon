// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.ecosystem.ha.HaLiveStateRepository
import de.faserf.search.HaEntityNoiseFilter
import de.faserf.search.ParsedSearchQuery
import de.faserf.search.SearchScope
import de.faserf.search.SmartHomeUniversalSearchProvider
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Android wrapper delegating directly to the centralized pure-JVM [SmartHomeUniversalSearchProvider]
 * from `repo-template` (strict HA hidden/disabled/config/diagnostic parity + Scenes/Scripts/Areas).
 */
class PhoneSmartHomeSearchProvider(
    private val haLiveRepo: HaLiveStateRepository,
    private val coroutineScope: CoroutineScope,
    private val entitiesSnapshot: () -> List<HaLiveEntity> = { haLiveRepo.state.value.entities },
    private val excludedPatternsProvider: () -> Set<String> = { emptySet() },
    @Suppress("UNUSED_PARAMETER")
    private val showHiddenProvider: () -> Boolean = { false },
) : UniversalSearchProvider {
    private val delegate = SmartHomeUniversalSearchProvider(
        entitiesSnapshot = entitiesSnapshot,
        excludedPatternsProvider = excludedPatternsProvider,
        germanLabels = true,
        onToggle = { eid -> coroutineScope.launch { haLiveRepo.toggle(eid) } },
        onSetBrightness = { eid, pct -> coroutineScope.launch { haLiveRepo.setLightBrightness(eid, pct) } },
        onSetClimateDelta = { eid, target -> coroutineScope.launch { haLiveRepo.setClimateTemperature(eid, target) } },
        onSetCover = { eid, open -> coroutineScope.launch { haLiveRepo.setCoverAction(eid, open = open) } },
        onMediaPlayPause = { eid -> coroutineScope.launch { haLiveRepo.mediaPlayPause(eid) } },
        onSetLock = { eid, lock -> coroutineScope.launch { haLiveRepo.setLockState(eid, lock = lock) } },
        onToggleArea = { _, entityIds, turnOn ->
            coroutineScope.launch {
                val service = if (turnOn) "turn_on" else "turn_off"
                entityIds.take(6).forEach { eid ->
                    val domain = eid.substringBefore('.')
                    if (domain in setOf("light", "switch", "fan", "input_boolean", "climate", "humidifier")) {
                        haLiveRepo.callService(domain, service, eid)
                    } else {
                        haLiveRepo.toggle(eid)
                    }
                }
            }
        },
    )

    override val id: String = delegate.id
    override val scope: SearchScope = delegate.scope
    override val isAsync: Boolean = delegate.isAsync
    override val supportsEmptyExplicitCommand: Boolean = delegate.supportsEmptyExplicitCommand

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> = delegate.search(query)

    companion object {
        fun filterInteractiveDevices(
            entities: List<HaLiveEntity>,
            excludedPatterns: Set<String> = emptySet(),
            @Suppress("UNUSED_PARAMETER")
            showHidden: Boolean = false,
        ): List<HaLiveEntity> = HaEntityNoiseFilter.filterSearchable(
            entities = entities,
            excludedPatterns = excludedPatterns,
            includeScenesAndScripts = true,
        )

        internal fun scoreDevice(entity: HaLiveEntity, ql: String, explicit: Boolean): Int? {
            if (ql.isEmpty()) return if (explicit) (if (entity.state == "on") 95 else 72) else null
            val base = de.faserf.search.CusmSearchScorer.scoreNormalized(
                query = ql,
                label = entity.name,
                keywords = "${entity.areaName} ${entity.domain}",
                description = entity.entityId,
            )
            if (base > 0.0) return base.toInt()
            val synonyms = domainSynonyms[entity.domain].orEmpty()
            return if (synonyms.any { it == ql || (ql.length >= 3 && it.startsWith(ql)) }) 58 else null
        }

        private val domainSynonyms = mapOf(
            "light" to listOf("light", "licht", "lampe", "led", "leds", "beleuchtung", "spot"),
            "switch" to listOf("switch", "steckdose", "schalter", "plug", "strom"),
            "fan" to listOf("fan", "ventilator", "lüfter", "lufter"),
            "cover" to listOf("cover", "rollo", "rollladen", "jalousie", "vorhang", "blinds"),
            "climate" to listOf("climate", "heizung", "thermostat", "klima", "temperatur"),
            "media_player" to listOf("tv", "fernseher", "speaker", "box", "media", "player", "soundbar"),
            "lock" to listOf("lock", "schloss", "tür", "tur", "door"),
            "vacuum" to listOf("vacuum", "staubsauger", "sauger", "roborock", "valetudo"),
            "scene" to listOf("scene", "szene", "mood", "stimmung"),
            "script" to listOf("script", "skript", "routine", "aktion"),
        )
    }
}
