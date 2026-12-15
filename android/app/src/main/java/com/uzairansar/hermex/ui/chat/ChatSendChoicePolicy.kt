package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.data.preferences.StreamingSendBehavior

/**
 * The choices a hold on the composer's send-while-responding pill offers (iOS
 * `ChatComposerSendButton.choices`, `ChatComposerSendGate.swift` 145-195, #345).
 *
 * Mid-run a tap on Send uses the Send While Responding default; holding it long enough (the mic's
 * hold, so the composer's two holds feel alike) opens the send-choice card and picking a row sends
 * this one message that way. A Hermes session with files staged takes them on a fresh turn only
 * (#1012), so with staged files Steer drops out and the rows are Queue and Stop and send; a draft
 * of staged files alone queues under every default and offers no card at all. A webui session's
 * Steer carries its staged files as an attached-files note (#856), so it keeps Steer.
 */
internal object ChatSendChoicePolicy {
    /** Whether staged files drop Steer from this send's choices (iOS `stagedFilesDropSteer`). */
    fun stagedFilesDropSteer(hasStagedAttachments: Boolean, isHostSessionCanonical: Boolean): Boolean =
        isHostSessionCanonical && hasStagedAttachments

    /**
     * The card's rows in the settings picker's order: Steer, Queue, Stop and send; with a Hermes
     * session's staged files only Queue and Stop and send, and none at all for staged files alone
     * or an empty draft.
     */
    fun choices(
        hasText: Boolean,
        hasStagedAttachments: Boolean,
        stagedFilesDropSteer: Boolean,
    ): List<StreamingSendBehavior> {
        if (stagedFilesDropSteer && !hasText) return emptyList()
        if (!hasText && !hasStagedAttachments) return emptyList()
        return if (stagedFilesDropSteer) {
            listOf(StreamingSendBehavior.Queue, StreamingSendBehavior.Interrupt)
        } else {
            listOf(
                StreamingSendBehavior.Steer,
                StreamingSendBehavior.Queue,
                StreamingSendBehavior.Interrupt,
            )
        }
    }
}
