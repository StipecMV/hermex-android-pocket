package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerSendAvailabilityPolicyTest {
    @Test
    fun textAloneIsSendable() {
        assertTrue(ComposerSendAvailabilityPolicy.hasSendableContent("hello", 0))
    }

    @Test
    fun attachmentsAloneAreSendable() {
        assertTrue(ComposerSendAvailabilityPolicy.hasSendableContent("", 1))
        assertTrue(ComposerSendAvailabilityPolicy.hasSendableContent("   ", 2))
    }

    @Test
    fun emptyComposerIsNotSendable() {
        assertFalse(ComposerSendAvailabilityPolicy.hasSendableContent("", 0))
        assertFalse(ComposerSendAvailabilityPolicy.hasSendableContent(" \n ", 0))
    }
}
