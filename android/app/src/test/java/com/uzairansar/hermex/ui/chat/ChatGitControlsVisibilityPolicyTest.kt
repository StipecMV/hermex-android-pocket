package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatGitControlsVisibilityPolicyTest {
    @Test
    fun disabledSettingHidesBothTurnEndGitSurfaces() {
        assertFalse(
            ChatGitControlsVisibilityPolicy.showsInlineCommitButton(
                showsGitControls = false,
                hasRepository = true,
                isStreaming = false,
                latestMessageRole = "assistant",
                hasCommittableChanges = true,
                isCommitting = false,
            ),
        )
        assertFalse(
            ChatGitControlsVisibilityPolicy.showsTurnChangesRecap(
                showsGitControls = false,
                hasRepository = true,
                isStreaming = false,
                latestMessageRole = "assistant",
            ),
        )
    }

    @Test
    fun disabledSettingHidesSurfacesEvenWhileACommitIsInFlight() {
        assertFalse(
            ChatGitControlsVisibilityPolicy.showsInlineCommitButton(
                showsGitControls = false,
                hasRepository = true,
                isStreaming = false,
                latestMessageRole = "assistant",
                hasCommittableChanges = false,
                isCommitting = true,
            ),
        )
    }

    @Test
    fun enabledSettingPreservesInlineCommitConditions() {
        assertTrue(showsInlineCommitButton())
        assertFalse(showsInlineCommitButton(hasRepository = false))
        assertFalse(showsInlineCommitButton(isStreaming = true))
        assertFalse(showsInlineCommitButton(latestMessageRole = "user"))
        assertFalse(showsInlineCommitButton(latestMessageRole = null))
        assertFalse(showsInlineCommitButton(hasCommittableChanges = false))
        assertTrue(showsInlineCommitButton(hasCommittableChanges = false, isCommitting = true))
    }

    @Test
    fun enabledSettingPreservesTurnChangesRecapConditions() {
        assertTrue(showsTurnChangesRecap())
        assertFalse(showsTurnChangesRecap(hasRepository = false))
        assertFalse(showsTurnChangesRecap(isStreaming = true))
        assertFalse(showsTurnChangesRecap(latestMessageRole = "user"))
        assertFalse(showsTurnChangesRecap(latestMessageRole = null))
    }

    private fun showsInlineCommitButton(
        hasRepository: Boolean = true,
        isStreaming: Boolean = false,
        latestMessageRole: String? = "assistant",
        hasCommittableChanges: Boolean = true,
        isCommitting: Boolean = false,
    ): Boolean = ChatGitControlsVisibilityPolicy.showsInlineCommitButton(
        showsGitControls = true,
        hasRepository = hasRepository,
        isStreaming = isStreaming,
        latestMessageRole = latestMessageRole,
        hasCommittableChanges = hasCommittableChanges,
        isCommitting = isCommitting,
    )

    private fun showsTurnChangesRecap(
        hasRepository: Boolean = true,
        isStreaming: Boolean = false,
        latestMessageRole: String? = "assistant",
    ): Boolean = ChatGitControlsVisibilityPolicy.showsTurnChangesRecap(
        showsGitControls = true,
        hasRepository = hasRepository,
        isStreaming = isStreaming,
        latestMessageRole = latestMessageRole,
    )
}
