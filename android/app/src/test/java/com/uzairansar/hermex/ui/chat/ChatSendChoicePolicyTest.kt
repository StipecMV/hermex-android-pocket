package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.data.preferences.StreamingSendBehavior
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ports the send-choice half of `ChatComposerSendGateTests.swift` (iOS `ChatComposerSendButton.choices`,
 * `ChatComposerSendGate.swift` 145-195, #345): Steer, Queue, Stop and send mid-run; a Hermes session's
 * staged files drop Steer (#1012) and offer no card at all for files alone; a webui session keeps Steer
 * because its Steer carries staged files as an attached-files note (#856).
 */
class ChatSendChoicePolicyTest {
    @Test
    fun choicesListSteerQueueAndInterruptForATextDraft() {
        assertEquals(
            listOf(StreamingSendBehavior.Steer, StreamingSendBehavior.Queue, StreamingSendBehavior.Interrupt),
            ChatSendChoicePolicy.choices(
                hasText = true,
                hasStagedAttachments = false,
                stagedFilesDropSteer = false,
            ),
        )
    }

    @Test
    fun stagedFilesOnAHermesSessionDropSteer() {
        assertEquals(
            listOf(StreamingSendBehavior.Queue, StreamingSendBehavior.Interrupt),
            ChatSendChoicePolicy.choices(
                hasText = true,
                hasStagedAttachments = true,
                stagedFilesDropSteer = true,
            ),
        )
    }

    @Test
    fun webuiStagedFilesKeepSteer() {
        assertEquals(
            listOf(StreamingSendBehavior.Steer, StreamingSendBehavior.Queue, StreamingSendBehavior.Interrupt),
            ChatSendChoicePolicy.choices(
                hasText = true,
                hasStagedAttachments = true,
                stagedFilesDropSteer = false,
            ),
        )
    }

    /** Staged files alone queue under every default: no other choice to hold for (iOS `queuesStagedFilesOnly`). */
    @Test
    fun stagedFilesAloneOfferNoCard() {
        assertTrue(
            ChatSendChoicePolicy.choices(
                hasText = false,
                hasStagedAttachments = true,
                stagedFilesDropSteer = true,
            ).isEmpty(),
        )
        assertEquals(
            listOf(StreamingSendBehavior.Steer, StreamingSendBehavior.Queue, StreamingSendBehavior.Interrupt),
            ChatSendChoicePolicy.choices(
                hasText = false,
                hasStagedAttachments = true,
                stagedFilesDropSteer = false,
            ),
        )
    }

    @Test
    fun anEmptyDraftOffersNoCard() {
        assertTrue(
            ChatSendChoicePolicy.choices(
                hasText = false,
                hasStagedAttachments = false,
                stagedFilesDropSteer = false,
            ).isEmpty(),
        )
    }

    @Test
    fun stagedFilesDropSteerOnlyForCanonicalSessionsWithAttachments() {
        assertTrue(ChatSendChoicePolicy.stagedFilesDropSteer(hasStagedAttachments = true, isHostSessionCanonical = true))
        assertFalse(ChatSendChoicePolicy.stagedFilesDropSteer(hasStagedAttachments = false, isHostSessionCanonical = true))
        assertFalse(ChatSendChoicePolicy.stagedFilesDropSteer(hasStagedAttachments = true, isHostSessionCanonical = false))
        assertFalse(ChatSendChoicePolicy.stagedFilesDropSteer(hasStagedAttachments = false, isHostSessionCanonical = false))
    }
}
