package com.uzairansar.hermex.ui.chat

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS `ChatStreamCoordinatorTests` regression matrix for a6aaf599 (#314): concurrent callers,
 * generation replacement and stream replacement.
 */
class ChatStreamRecoveryCoordinatorTest {
    @Test
    fun overlappingRecoveriesForOneStreamShareOneAttempt() = runTest {
        val coordinator = ChatStreamRecoveryCoordinator()
        val generation = coordinator.generation()
        val gate = CompletableDeferred<Unit>()
        var statusChecks = 0
        var restarts = 0

        val owner = launch(start = CoroutineStart.UNDISPATCHED) {
            coordinator.recover("stream-1", generation) { _ ->
                statusChecks += 1
                gate.await()
                restarts += 1
            }
        }
        assertTrue(coordinator.isRecovering("stream-1"))

        var joinerReturned = false
        val joiner = launch(start = CoroutineStart.UNDISPATCHED) {
            coordinator.recover("stream-1", generation) { _ -> statusChecks += 1 }
            joinerReturned = true
        }

        // The joining caller waits for the shared attempt instead of checking the status again.
        assertFalse(joinerReturned)
        assertEquals(1, statusChecks)

        gate.complete(Unit)
        owner.join()
        joiner.join()

        assertTrue(joinerReturned)
        assertEquals(1, statusChecks)
        assertEquals(1, restarts)
        assertFalse(coordinator.isRecovering("stream-1"))
    }

    @Test
    fun aNewRunGenerationFencesTheAttemptAndFreesTheSlot() = runTest {
        val coordinator = ChatStreamRecoveryCoordinator()
        val generation = coordinator.generation()
        val started = CompletableDeferred<ChatStreamRecoveryCoordinator.Claim>()
        val gate = CompletableDeferred<Unit>()
        var appliedAfterFence = 0

        val owner = launch(start = CoroutineStart.UNDISPATCHED) {
            coordinator.recover("stream-1", generation) { claim ->
                started.complete(claim)
                gate.await()
                if (coordinator.isCurrent(claim)) appliedAfterFence += 1
            }
        }
        val claim = started.await()
        assertTrue(coordinator.isCurrent(claim))

        // A new run (or a session load): iOS `runGeneration &+= 1` + `invalidateReconnectTask`.
        val nextGeneration = coordinator.newGeneration()
        assertNotEquals(claim.generation, nextGeneration)
        assertFalse(coordinator.isCurrent(claim))
        assertFalse(coordinator.isRecovering("stream-1"))

        // The replacement run recovers on its own instead of joining the fenced attempt.
        var replacementAttempts = 0
        coordinator.recover("stream-1", nextGeneration) { replacementClaim ->
            assertTrue(coordinator.isCurrent(replacementClaim))
            replacementAttempts += 1
        }

        gate.complete(Unit)
        owner.join()

        assertEquals(1, replacementAttempts)
        assertEquals(0, appliedAfterFence)
    }

    @Test
    fun fencingReleasesAJoiningCallerWithoutStartingASecondAttempt() = runTest {
        val coordinator = ChatStreamRecoveryCoordinator()
        val generation = coordinator.generation()
        val gate = CompletableDeferred<Unit>()

        val owner = launch(start = CoroutineStart.UNDISPATCHED) {
            coordinator.recover("stream-1", generation) { _ -> gate.await() }
        }
        var joinerRan = 0
        var joinerReturned = false
        val joiner = launch(start = CoroutineStart.UNDISPATCHED) {
            coordinator.recover("stream-1", generation) { _ -> joinerRan += 1 }
            joinerReturned = true
        }
        assertFalse(joinerReturned)

        coordinator.newGeneration()
        runCurrent()

        assertTrue(joinerReturned)
        assertEquals(0, joinerRan)

        gate.complete(Unit)
        owner.join()
        joiner.join()
        assertEquals(0, joinerRan)
    }

    @Test
    fun aReplacementStreamTakesTheSlotAndFencesTheOldRecovery() = runTest {
        val coordinator = ChatStreamRecoveryCoordinator()
        val generation = coordinator.generation()
        val oldGate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<ChatStreamRecoveryCoordinator.Claim>()
        var oldAttempts = 0
        var oldAppliedAfterFence = 0
        var newAttempts = 0

        val old = launch(start = CoroutineStart.UNDISPATCHED) {
            coordinator.recover("stream-old", generation) { claim ->
                started.complete(claim)
                oldAttempts += 1
                oldGate.await()
                if (coordinator.isCurrent(claim)) oldAppliedAfterFence += 1
            }
        }
        val staleClaim = started.await()
        assertTrue(coordinator.isRecovering("stream-old"))

        // One recovery task: a replacement stream takes ownership and the old one is fenced.
        coordinator.recover("stream-new", generation) { _ -> newAttempts += 1 }
        assertEquals(1, newAttempts)
        assertFalse(coordinator.isCurrent(staleClaim))
        assertFalse(coordinator.isRecovering("stream-old"))

        oldGate.complete(Unit)
        old.join()
        assertEquals(1, oldAttempts)
        assertEquals(0, oldAppliedAfterFence)
        assertFalse(coordinator.isRecovering("stream-new"))
    }
}
