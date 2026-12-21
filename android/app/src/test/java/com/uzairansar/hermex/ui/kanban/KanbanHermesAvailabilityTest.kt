package com.uzairansar.hermex.ui.kanban

import com.uzairansar.hermex.core.model.KanbanCapabilityUnavailable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KanbanHermesAvailabilityTest {
    @Test
    fun absentPluginMapsToUnavailableStateInBoardAndCardDetail() {
        assertEquals(KanbanAvailability.Unavailable, kanbanAvailabilityFor(KanbanCapabilityUnavailable))
        assertEquals(
            KanbanCardDetailAvailability.Unavailable,
            detailAvailabilityFor(KanbanCapabilityUnavailable),
        )
        assertTrue(isMissingKanbanCapability(KanbanCapabilityUnavailable))
    }

    @Test
    fun absentPluginNeverMapsToIncompatibleContractBanner() {
        assertTrue(kanbanAvailabilityFor(KanbanCapabilityUnavailable) != KanbanAvailability.IncompatibleContract)
        assertTrue(detailAvailabilityFor(KanbanCapabilityUnavailable) != KanbanCardDetailAvailability.IncompatibleContract)
    }
}
