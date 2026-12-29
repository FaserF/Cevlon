// SPDX-License-Identifier: MIT
package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CustomMetricWidgetLoaderTest {
    @Test
    fun extractsNestedJsonPathAndArrayIndices() {
        val json = """{"data":{"solar":{"watts":1420.0,"inverters":[{"temp":41.5}]}}}"""
        assertEquals("1420", CustomMetricWidgetLoader.extractJsonPath(json, "$.data.solar.watts"))
        assertEquals("41.50", CustomMetricWidgetLoader.extractJsonPath(json, "data.solar.inverters[0].temp"))
        assertNull(CustomMetricWidgetLoader.extractJsonPath(json, "data.missing.key"))
    }
}
