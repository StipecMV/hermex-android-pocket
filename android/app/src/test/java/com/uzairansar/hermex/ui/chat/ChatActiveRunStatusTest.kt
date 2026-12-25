package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Ports `ChatActiveRunStatusPolicyTests` and `testWorkingElapsedLabelUsesCompactUnits` from
 * `HermesMobileTests/TranscriptDisplayModelTests.swift` (iOS `fcafd000`, #904).
 */
class ChatActiveRunStatusTest {
    private val now = 1_700_000_133_000L

    @Test
    fun statusHidesWhenTranscriptBottomIsVisible() {
        assertNull(
            ChatActiveRunStatusPolicy.presentation(
                isStartingChat = false,
                hasActiveStream = true,
                activeStreamRecoveryState = ActiveStreamRecoveryState.Idle,
                isCancellingStream = false,
                isScrolledNearBottom = true,
                activeRunStartedAtMillis = null,
            ),
        )
    }

    /** #622: the inline status above the composer stays visible at the transcript's bottom. */
    @Test
    fun persistentStatusShowsActiveRunAtBottom() {
        val startedAt = now - 145_000L
        val presentation = ChatActiveRunStatusPolicy.persistentPresentation(
            isStartingChat = false,
            hasActiveStream = true,
            activeStreamRecoveryState = ActiveStreamRecoveryState.Idle,
            isCancellingStream = false,
            activeRunStartedAtMillis = startedAt,
        )

        assertEquals(ChatActiveRunStatusKind.Active, presentation?.kind)
        assertEquals(startedAt, presentation?.startedAtMillis)
        assertEquals("2m 25s", ChatWorkingElapsedFormatter.label(startedAt, now))
    }

    /** #622: the inline status keeps every other kind's priority and elapsed-time rules. */
    @Test
    fun persistentStatusRespectsEveryNonActiveState() {
        data class Case(
            val isStartingChat: Boolean = false,
            val hasActiveStream: Boolean = false,
            val recovery: ActiveStreamRecoveryState = ActiveStreamRecoveryState.Idle,
            val isCancellingStream: Boolean = false,
            val isWaitingForUser: Boolean = false,
            val expected: ChatActiveRunStatusKind,
        )

        val cases = listOf(
            Case(isCancellingStream = true, hasActiveStream = true, expected = ChatActiveRunStatusKind.Stopping),
            Case(isStartingChat = true, expected = ChatActiveRunStatusKind.Starting),
            Case(recovery = ActiveStreamRecoveryState.Checking, hasActiveStream = true, expected = ChatActiveRunStatusKind.Checking),
            Case(recovery = ActiveStreamRecoveryState.Reconnecting, hasActiveStream = true, expected = ChatActiveRunStatusKind.Reconnecting),
            Case(isWaitingForUser = true, expected = ChatActiveRunStatusKind.WaitingForUser),
        )

        for (case in cases) {
            val presentation = ChatActiveRunStatusPolicy.persistentPresentation(
                isStartingChat = case.isStartingChat,
                hasActiveStream = case.hasActiveStream,
                activeStreamRecoveryState = case.recovery,
                isCancellingStream = case.isCancellingStream,
                activeRunStartedAtMillis = now - 145_000L,
                isWaitingForUser = case.isWaitingForUser,
            )

            assertEquals(case.expected, presentation?.kind)
            assertNull("${case.expected} must not tick an elapsed counter", presentation?.startedAtMillis)
        }
    }

    @Test
    fun persistentStatusHidesWhenIdle() {
        assertNull(
            ChatActiveRunStatusPolicy.persistentPresentation(
                isStartingChat = false,
                hasActiveStream = false,
                activeStreamRecoveryState = ActiveStreamRecoveryState.Idle,
                isCancellingStream = false,
                activeRunStartedAtMillis = null,
            ),
        )
    }

    @Test
    fun persistentStatusCarriesCompactingOnlyForAnActiveRun() {
        val active = ChatActiveRunStatusPolicy.persistentPresentation(
            isStartingChat = false,
            hasActiveStream = true,
            activeStreamRecoveryState = ActiveStreamRecoveryState.Idle,
            isCancellingStream = false,
            activeRunStartedAtMillis = 1_000L,
            isCompacting = true,
        )
        assertEquals(ChatActiveRunStatusKind.Active, active?.kind)
        assertEquals(true, active?.isCompacting)

        val waiting = ChatActiveRunStatusPolicy.persistentPresentation(
            isStartingChat = false,
            hasActiveStream = true,
            activeStreamRecoveryState = ActiveStreamRecoveryState.Idle,
            isCancellingStream = false,
            activeRunStartedAtMillis = 1_000L,
            isWaitingForUser = true,
            isCompacting = true,
        )
        assertEquals(false, waiting?.isCompacting)
    }

    /** #622: iOS `ChatWorkingRowPolicy` hides the transcript's "Working for" row on stop or wait. */
    @Test
    fun workingRowStartsAtActiveRunUnlessStoppingOrWaitingForUser() {
        val startedAt = now - 145_000L

        assertEquals(
            startedAt,
            ChatWorkingRowPolicy.startedAt(
                activeRunStartedAtMillis = startedAt,
                isCancellingStream = false,
                hasPendingClarificationPrompt = false,
            ),
        )
        assertNull(
            ChatWorkingRowPolicy.startedAt(
                activeRunStartedAtMillis = startedAt,
                isCancellingStream = true,
                hasPendingClarificationPrompt = false,
            ),
        )
        assertNull(
            ChatWorkingRowPolicy.startedAt(
                activeRunStartedAtMillis = startedAt,
                isCancellingStream = false,
                hasPendingClarificationPrompt = true,
            ),
        )
        assertNull(
            ChatWorkingRowPolicy.startedAt(
                activeRunStartedAtMillis = null,
                isCancellingStream = false,
                hasPendingClarificationPrompt = false,
            ),
        )
    }

    @Test
    fun statusShowsActiveRunWhenScrolledAwayFromBottom() {
        val presentation = ChatActiveRunStatusPolicy.presentation(
            isStartingChat = false,
            hasActiveStream = true,
            activeStreamRecoveryState = ActiveStreamRecoveryState.Idle,
            isCancellingStream = false,
            isScrolledNearBottom = false,
            activeRunStartedAtMillis = null,
        )

        assertEquals(ChatActiveRunStatusKind.Active, presentation?.kind)
        assertNull("an active run with no known start shows no time", presentation?.startedAtMillis)
    }

    @Test
    fun statusShowsStartingBeforeStreamIDExists() {
        val presentation = ChatActiveRunStatusPolicy.presentation(
            isStartingChat = true,
            hasActiveStream = false,
            activeStreamRecoveryState = ActiveStreamRecoveryState.Idle,
            isCancellingStream = false,
            isScrolledNearBottom = false,
            activeRunStartedAtMillis = null,
        )

        assertEquals(ChatActiveRunStatusKind.Starting, presentation?.kind)
    }

    @Test
    fun statusPrioritizesRecoveryStateOverGenericActiveRun() {
        val presentation = ChatActiveRunStatusPolicy.presentation(
            isStartingChat = false,
            hasActiveStream = true,
            activeStreamRecoveryState = ActiveStreamRecoveryState.Reconnecting,
            isCancellingStream = false,
            isScrolledNearBottom = false,
            activeRunStartedAtMillis = null,
        )

        assertEquals(ChatActiveRunStatusKind.Reconnecting, presentation?.kind)
        assertEquals("Hermes is reconnecting the response stream", presentation?.kind?.accessibilityKey)
    }

    @Test
    fun statusPrioritizesCancellationOverOtherStates() {
        val presentation = ChatActiveRunStatusPolicy.presentation(
            isStartingChat = true,
            hasActiveStream = true,
            activeStreamRecoveryState = ActiveStreamRecoveryState.Checking,
            isCancellingStream = true,
            isScrolledNearBottom = false,
            activeRunStartedAtMillis = null,
        )

        assertEquals(ChatActiveRunStatusKind.Stopping, presentation?.kind)
    }

    @Test
    fun statusHidesWhenIdleAndNoRunIsStarting() {
        assertNull(
            ChatActiveRunStatusPolicy.presentation(
                isStartingChat = false,
                hasActiveStream = false,
                activeStreamRecoveryState = ActiveStreamRecoveryState.Idle,
                isCancellingStream = false,
                isScrolledNearBottom = false,
                activeRunStartedAtMillis = null,
            ),
        )
    }

    @Test
    fun activePresentationShowsElapsedSinceRunStart() {
        val startedAt = now - 133_000L
        val presentation = ChatActiveRunStatusPolicy.presentation(
            isStartingChat = false,
            hasActiveStream = true,
            activeStreamRecoveryState = ActiveStreamRecoveryState.Idle,
            isCancellingStream = false,
            isScrolledNearBottom = false,
            activeRunStartedAtMillis = startedAt,
        )

        assertEquals(ChatActiveRunStatusKind.Active, presentation?.kind)
        assertEquals(startedAt, presentation?.startedAtMillis)
        assertEquals("2m 13s", ChatWorkingElapsedFormatter.label(startedAt, now))
        assertEquals("2 minutes, 13 seconds", ChatWorkingElapsedFormatter.spokenLabel(startedAt, now))
    }

    @Test
    fun recoveryKindsIgnoreRunStart() {
        val expectations = listOf(
            ActiveStreamRecoveryState.Checking to ChatActiveRunStatusKind.Checking,
            ActiveStreamRecoveryState.Reconnecting to ChatActiveRunStatusKind.Reconnecting,
        )

        for ((recovery, expected) in expectations) {
            val presentation = ChatActiveRunStatusPolicy.presentation(
                isStartingChat = false,
                hasActiveStream = true,
                activeStreamRecoveryState = recovery,
                isCancellingStream = false,
                isScrolledNearBottom = false,
                activeRunStartedAtMillis = now - 133_000L,
            )

            assertEquals(expected, presentation?.kind)
            assertNull("$recovery must not tick an elapsed counter", presentation?.startedAtMillis)
        }
    }

    @Test
    fun waitingForUserIsItsOwnKind() {
        val presentation = ChatActiveRunStatusPolicy.presentation(
            isStartingChat = false,
            hasActiveStream = false,
            activeStreamRecoveryState = ActiveStreamRecoveryState.Idle,
            isCancellingStream = false,
            isScrolledNearBottom = false,
            activeRunStartedAtMillis = null,
            isWaitingForUser = true,
        )

        assertEquals(ChatActiveRunStatusKind.WaitingForUser, presentation?.kind)
        assertEquals("Waiting for you", presentation?.kind?.labelKey)
    }

    /** Every kind names a catalog key the iOS catalog carries. */
    @Test
    fun everyKindCarriesItsIOSLabelKeys() {
        for (kind in ChatActiveRunStatusKind.entries) {
            assertEquals(ChatActiveRunStatusKind.entries.size, ChatActiveRunStatusKind.entries.map { it.labelKey }.toSet().size)
            assertEquals(ChatActiveRunStatusKind.entries.size, ChatActiveRunStatusKind.entries.map { it.accessibilityKey }.toSet().size)
        }
        assertEquals("Starting response", ChatActiveRunStatusKind.Starting.labelKey)
        assertEquals("Hermes is working", ChatActiveRunStatusKind.Active.labelKey)
        assertEquals("Checking stream", ChatActiveRunStatusKind.Checking.labelKey)
        assertEquals("Reconnecting stream", ChatActiveRunStatusKind.Reconnecting.labelKey)
        assertEquals("Waiting for network", ChatActiveRunStatusKind.WaitingForNetwork.labelKey)
        assertEquals("Stopping response", ChatActiveRunStatusKind.Stopping.labelKey)
        assertEquals("Waiting for you", ChatActiveRunStatusKind.WaitingForUser.labelKey)
    }

    /**
     * #647: the pill is the only working indicator and reads the transcript row's own copy —
     * "Working for %@" (or "Compacting context · %@"), every other kind its label.
     */
    @Test
    fun theActivePillReadsTheWorkingRowCopy() {
        assertEquals(
            ChatWorkingRowLabel.workingKey,
            chatActiveRunStatusLabelKey(ChatActiveRunStatusKind.Active, hasElapsed = true, isCompacting = false),
        )
        assertEquals(
            ChatWorkingRowLabel.compactingKey,
            chatActiveRunStatusLabelKey(ChatActiveRunStatusKind.Active, hasElapsed = true, isCompacting = true),
        )
        assertEquals(
            "Hermes is working",
            chatActiveRunStatusLabelKey(ChatActiveRunStatusKind.Active, hasElapsed = false, isCompacting = false),
        )
        for (kind in ChatActiveRunStatusKind.entries.filter { it != ChatActiveRunStatusKind.Active }) {
            assertEquals(
                kind.labelKey,
                chatActiveRunStatusLabelKey(kind, hasElapsed = true, isCompacting = true),
            )
        }
    }

    @Test
    fun workingElapsedLabelUsesCompactUnits() {
        val startedAt = 1_700_000_000_000L

        assertEquals("0s", ChatWorkingElapsedFormatter.label(startedAt, startedAt))
        assertEquals("5s", ChatWorkingElapsedFormatter.label(startedAt, startedAt + 5_900))
        assertEquals("1m 4s", ChatWorkingElapsedFormatter.label(startedAt, startedAt + 64_000))
        assertEquals("1h 2m 3s", ChatWorkingElapsedFormatter.label(startedAt, startedAt + 3_723_000))
        assertEquals("0s", ChatWorkingElapsedFormatter.label(startedAt, startedAt - 30_000))
        assertEquals(
            "1 minute, 4 seconds",
            ChatWorkingElapsedFormatter.spokenLabel(startedAt, startedAt + 64_000),
        )
    }

    @Test
    fun spokenLabelPluralizesUnits() {
        assertEquals("0 seconds", ChatWorkingElapsedFormatter.spokenLabel(0.0))
        assertEquals("1 second", ChatWorkingElapsedFormatter.spokenLabel(1.0))
        assertEquals("59 seconds", ChatWorkingElapsedFormatter.spokenLabel(59.0))
        assertEquals("1 minute", ChatWorkingElapsedFormatter.spokenLabel(60.0))
        assertEquals("1 hour, 2 minutes, 3 seconds", ChatWorkingElapsedFormatter.spokenLabel(3_723.0))
    }
}
