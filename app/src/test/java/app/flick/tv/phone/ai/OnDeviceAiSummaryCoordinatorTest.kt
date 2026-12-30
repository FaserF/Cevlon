// SPDX-License-Identifier: MIT
package app.flick.tv.phone.ai

import de.faserf.common.news.SummarySource
import de.faserf.pixelai.AiExecutionTier
import org.junit.Assert.assertEquals
import org.junit.Test

class OnDeviceAiSummaryCoordinatorTest {
    @Test
    fun mapsExecutionTiersToProvenanceLabels() {
        assertEquals(ProvenanceKind.NANO, provenanceForTier(AiExecutionTier.ON_DEVICE_NPU_MANAGER))
        assertEquals(ProvenanceKind.NANO, provenanceForTier(AiExecutionTier.ON_DEVICE_AICORE_NANO))
        assertEquals(ProvenanceKind.OFFLINE, provenanceForTier(AiExecutionTier.ON_DEVICE_HEURISTIC))
        assertEquals(ProvenanceKind.CLOUD, provenanceForTier(AiExecutionTier.OMNIROUTE_FALLBACK))
        assertEquals("Nano", provenanceForTier(AiExecutionTier.ON_DEVICE_AICORE_NANO).label)
    }

    @Test
    fun mapsSummarySourcesToProvenanceLabelsAndTiers() {
        assertEquals(ProvenanceKind.NANO, provenanceForSource(SummarySource.ON_DEVICE_NANO))
        assertEquals(ProvenanceKind.OFFLINE, provenanceForSource(SummarySource.EXTRACTIVE_LOCAL))
        assertEquals(ProvenanceKind.CLOUD, provenanceForSource(SummarySource.OMNIROUTE_AI))
        assertEquals(ProvenanceKind.CLOUD, provenanceForSource(SummarySource.HERMES_AI))
        assertEquals(SummarySource.ON_DEVICE_NANO, tierToSummarySource(AiExecutionTier.ON_DEVICE_AICORE_NANO))
        assertEquals(SummarySource.EXTRACTIVE_LOCAL, tierToSummarySource(AiExecutionTier.ON_DEVICE_HEURISTIC))
        assertEquals(AiExecutionTier.OMNIROUTE_FALLBACK, summarySourceToTier(SummarySource.OMNIROUTE_AI))
    }
}
