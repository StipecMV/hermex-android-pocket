package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #43 / iOS 75211ad0: with the Git Actions toggle off, *every* chat git surface is hidden —
 * not just the toolbar button — and with it on, each surface keeps its own workspace, stream
 * and turn gate. The matrix runs every combination so a future call site cannot re-derive the
 * rule and get a different answer.
 */
class ChatGitControlsVisibilityMatrixTest {
    @Test
    fun theDisabledToggleHidesBothSurfacesForEveryCombinationOfTheOtherInputs() {
        val roles = listOf("assistant", "user", "tool", null, "")
        var combinations = 0

        for (hasRepository in booleans) {
            for (isStreaming in booleans) {
                for (hasCommittableChanges in booleans) {
                    for (isCommitting in booleans) {
                        for (role in roles) {
                            combinations += 1
                            assertFalse(
                                "inline commit leaked with the toggle off " +
                                    "(repo=$hasRepository streaming=$isStreaming " +
                                    "changes=$hasCommittableChanges committing=$isCommitting role=$role)",
                                ChatGitControlsVisibilityPolicy.showsInlineCommitButton(
                                    showsGitControls = false,
                                    hasRepository = hasRepository,
                                    isStreaming = isStreaming,
                                    latestMessageRole = role,
                                    hasCommittableChanges = hasCommittableChanges,
                                    isCommitting = isCommitting,
                                ),
                            )
                            assertFalse(
                                "turn recap leaked with the toggle off " +
                                    "(repo=$hasRepository streaming=$isStreaming role=$role)",
                                ChatGitControlsVisibilityPolicy.showsTurnChangesRecap(
                                    showsGitControls = false,
                                    hasRepository = hasRepository,
                                    isStreaming = isStreaming,
                                    latestMessageRole = role,
                                ),
                            )
                        }
                    }
                }
            }
        }

        assertEquals(2 * 2 * 2 * 2 * roles.size, combinations)
    }

    /**
     * The recap is the weaker of the two: whenever the inline commit is shown the recap must
     * be too, or a turn could offer a commit with no list of what it would commit.
     */
    @Test
    fun theRecapIsShownWheneverTheInlineCommitIsShown() {
        val roles = listOf("assistant", "user", null)

        for (showsGitControls in booleans) {
            for (hasRepository in booleans) {
                for (isStreaming in booleans) {
                    for (hasCommittableChanges in booleans) {
                        for (isCommitting in booleans) {
                            for (role in roles) {
                                val recap = ChatGitControlsVisibilityPolicy.showsTurnChangesRecap(
                                    showsGitControls = showsGitControls,
                                    hasRepository = hasRepository,
                                    isStreaming = isStreaming,
                                    latestMessageRole = role,
                                )
                                val inline = ChatGitControlsVisibilityPolicy.showsInlineCommitButton(
                                    showsGitControls = showsGitControls,
                                    hasRepository = hasRepository,
                                    isStreaming = isStreaming,
                                    latestMessageRole = role,
                                    hasCommittableChanges = hasCommittableChanges,
                                    isCommitting = isCommitting,
                                )

                                if (inline) assertTrue("inline commit without its recap", recap)
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun onlyTheExactAssistantRoleCountsAsASettledAssistantTurn() {
        listOf("Assistant", "ASSISTANT", " assistant", "assistant ", "assistants", "assistant\n", "")
            .forEach { role ->
                assertFalse(
                    "role \"$role\" must not be read as an assistant turn",
                    ChatGitControlsVisibilityPolicy.showsTurnChangesRecap(
                        showsGitControls = true,
                        hasRepository = true,
                        isStreaming = false,
                        latestMessageRole = role,
                    ),
                )
            }

        assertTrue(
            ChatGitControlsVisibilityPolicy.showsTurnChangesRecap(
                showsGitControls = true,
                hasRepository = true,
                isStreaming = false,
                latestMessageRole = "assistant",
            ),
        )
    }

    @Test
    fun aStreamInFlightHidesBothSurfacesEvenWithChangesToCommit() {
        assertFalse(
            ChatGitControlsVisibilityPolicy.showsInlineCommitButton(
                showsGitControls = true,
                hasRepository = true,
                isStreaming = true,
                latestMessageRole = "assistant",
                hasCommittableChanges = true,
                isCommitting = true,
            ),
        )
        assertFalse(
            ChatGitControlsVisibilityPolicy.showsTurnChangesRecap(
                showsGitControls = true,
                hasRepository = true,
                isStreaming = true,
                latestMessageRole = "assistant",
            ),
        )
    }

    /** A commit already in flight is itself a reason to show the inline control. */
    @Test
    fun theInlineControlSurvivesAnEmptyChangeListWhenACommitIsRunning() {
        assertFalse(
            ChatGitControlsVisibilityPolicy.showsInlineCommitButton(
                showsGitControls = true,
                hasRepository = true,
                isStreaming = false,
                latestMessageRole = "assistant",
                hasCommittableChanges = false,
                isCommitting = false,
            ),
        )
        assertTrue(
            ChatGitControlsVisibilityPolicy.showsInlineCommitButton(
                showsGitControls = true,
                hasRepository = true,
                isStreaming = false,
                latestMessageRole = "assistant",
                hasCommittableChanges = false,
                isCommitting = true,
            ),
        )
        // ...while the recap still needs no commit state at all.
        assertTrue(
            ChatGitControlsVisibilityPolicy.showsTurnChangesRecap(
                showsGitControls = true,
                hasRepository = true,
                isStreaming = false,
                latestMessageRole = "assistant",
            ),
        )
    }

    private companion object {
        val booleans = listOf(false, true)
    }
}
