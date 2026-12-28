package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #672: the "Custom Model" block (exact model ID + provider fields, the "Use Custom"
 * button and its favourite star) is dead weight on a Hermes host — `model.options` is
 * authoritative there, so a typed pick can only resolve onto a catalog row — and is hidden;
 * a webui host keeps it unchanged.
 */
class ModelPickerCustomEntryPolicyTest {

    @Test
    fun aHermesHostHidesTheCustomModelBlock() {
        assertFalse("Hermes host: no Custom Model fields, no Use Custom, no star", showsCustomModelEntry(isHermesHost = true))
    }

    @Test
    fun aWebuiHostKeepsTheCustomModelBlock() {
        assertTrue("webui host keeps Use Custom and its star", showsCustomModelEntry(isHermesHost = false))
    }
}
