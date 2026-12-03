package com.uzairansar.hermex.move

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A journal's numbered lines, and the one place a line's number is handed out.
 *
 * iOS gets this for free: `MoveToHermesJournal` is `@MainActor`, so `append` reads
 * `events.count + 1`, writes the line and appends to `events` with nothing else running between.
 * Android's journal is a Room row keyed by `(journalKey, seq)`, and `MoveToHermesReconcile.apply`
 * appends from up to [MoveToHermesRequests.PER_SERVER] coroutines at once — so the sequence and
 * the insert have to be one critical section, or two appends compute the same number and the
 * second insert aborts on the primary key (a `MoveJournalFailure`, hence `MovePause.SaveFailed`).
 *
 * The [Mutex] covers the whole sequence-plus-[insert] step, which is the part that can suspend.
 * [events] is a published snapshot, so a reader never sees a half-applied append and never needs
 * the lock.
 */
internal class MoveJournalAppender(
    events: List<MoveJournalEvent>,
    /** Stores line `seq`; throws [MoveJournalFailure] when it can't, leaving it unnumbered. */
    private val insert: suspend (seq: Int, event: MoveJournalEvent) -> Unit,
) {
    private val mutex = Mutex()
    private val written = ArrayList(events)

    @Volatile
    private var snapshot: List<MoveJournalEvent> = written.toList()

    /** Every line stored so far, oldest first. */
    val events: List<MoveJournalEvent>
        get() = snapshot

    /** Numbers [event] and stores it; returns once it is on disk. */
    suspend fun append(event: MoveJournalEvent) {
        mutex.withLock {
            insert(written.size + 1, event)
            written += event
            snapshot = written.toList()
        }
    }

    /** Forgets every line, after the journal itself is gone. */
    suspend fun clear() {
        mutex.withLock {
            written.clear()
            snapshot = emptyList()
        }
    }
}
