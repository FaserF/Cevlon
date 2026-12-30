// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import de.faserf.ecosystem.ha.HaLiveEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSmartWidgetHelpersTest {
    private fun entity(id: String, domain: String, name: String, state: String, temp: String = "") =
        HaLiveEntity(entityId = id, domain = domain, name = name, state = state, detail = state, currentTemp = temp)

    @Test
    fun selectFeaturedHaEntitiesPrioritizesActiveAndControllable() {
        val entities = listOf(
            entity("sensor.cpu", "sensor", "CPU", "42"),
            entity("light.dead", "light", "Dead Lamp", "unavailable"),
            entity("switch.desk", "switch", "Desk", "off"),
            entity("light.hall", "light", "Hall", "off"),
            entity("light.living", "light", "Living", "on"),
            entity("climate.home", "climate", "Thermostat", "heat", temp = "21"),
        )
        val selected = PhoneSmartWidgetHelpers.selectFeaturedHaEntities(entities, 3)
        assertEquals(listOf("light.living", "light.hall", "climate.home"), selected.map { it.entityId })
    }

    @Test
    fun haSummaryLabelReportsActiveCountAndClimateTemp() {
        val entities = listOf(
            entity("light.a", "light", "A", "on"),
            entity("light.b", "light", "B", "on"),
            entity("climate.main", "climate", "Main", "heat", temp = "21"),
        )
        assertEquals("2 lights on · 21°", PhoneSmartWidgetHelpers.haSummaryLabel(entities, german = false))
        assertEquals("2 Licht · 21°", PhoneSmartWidgetHelpers.haSummaryLabel(entities, german = true))
        assertEquals("All off", PhoneSmartWidgetHelpers.haSummaryLabel(emptyList(), german = false))
    }

    @Test
    fun maxHaItemsAndTapRoutingCoverWidgetTypes() {
        assertEquals(2, PhoneSmartWidgetHelpers.maxHaItemsForSpan(2, 1))
        assertEquals(3, PhoneSmartWidgetHelpers.maxHaItemsForSpan(3, 1))
        assertEquals(4, PhoneSmartWidgetHelpers.maxHaItemsForSpan(2, 2))
        assertEquals(6, PhoneSmartWidgetHelpers.maxHaItemsForSpan(4, 2))
        assertEquals("smart_home", PhoneSmartWidgetHelpers.resolveTapTargetKey("HOME_CONTROLS"))
        assertEquals("media_player", PhoneSmartWidgetHelpers.resolveTapTargetKey("MEDIA_NOW_PLAYING"))
        assertEquals("media_hub", PhoneSmartWidgetHelpers.resolveTapTargetKey("JELLYFIN_PICKS"))
        assertEquals("hermes", PhoneSmartWidgetHelpers.resolveTapTargetKey("HERMES_AI"))
        assertEquals("agents", PhoneSmartWidgetHelpers.resolveTapTargetKey("FLEET_STATUS"))
        assertEquals("integrations", PhoneSmartWidgetHelpers.resolveTapTargetKey("OPENWRT"))
        assertEquals("notifications", PhoneSmartWidgetHelpers.resolveTapTargetKey("LIVE_UPDATES"))
        assertEquals("private_dns", PhoneSmartWidgetHelpers.resolveTapTargetKey("PRIVATE_DNS"))
        assertEquals("tailscale", PhoneSmartWidgetHelpers.resolveTapTargetKey("TAILSCALE"))
        assertEquals("dbf", PhoneSmartWidgetHelpers.resolveTapTargetKey("DBF_DEPARTURES"))
        assertEquals("discover", PhoneSmartWidgetHelpers.resolveTapTargetKey("WEATHER"))
        assertTrue(PhoneSmartWidgetHelpers.isEntityActive(entity("media_player.tv", "media_player", "TV", "playing")))
    }
}
