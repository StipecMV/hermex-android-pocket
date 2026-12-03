package com.uzairansar.hermex.move

import com.uzairansar.hermex.move.MoveToHermesReconcile.Operation
import com.uzairansar.hermex.move.MoveToHermesReconcile.Outcome
import com.uzairansar.hermex.move.MoveToHermesReconcile.Planned

/**
 * The two servers a Move runs between (#1216): the webui source and the Hermes destination. One
 * journal per pair, so the same source moving to two destinations, or two sources moving to one,
 * keep separate records.
 *
 * iOS hashes both ids into a folder name; Android keys stored rows by [id], which is the same two
 * ids joined by a character no address can hold.
 */
data class MoveJournalKey(
    /** The webui server's id. */
    val source: String,
    /** The Hermes server's id. */
    val destination: String,
) {
    /** The stable id the journal's rows are keyed by. */
    val id: String get() = "$source\u0000$destination"
}

/**
 * One line of a Move's journal (iOS `MoveToHermesEvent`). An intent ([Planned], [Changing],
 * [Finished]) is on disk before what it names is sent or saved anywhere else; [Changed] records
 * what became of a write.
 *
 * A line is only ever written once: [Changed] for the same field as an earlier one means the
 * earlier result was unknown and a settle read replaced it, which the progress fold handles the
 * way iOS does (last outcome wins, the last write logged is the attempted one).
 */
sealed interface MoveJournalEvent {
    /** The plans read from Hermes; nothing in them is sent before this line is on disk. */
    data class Plans(val plans: Map<String, Planned>) : MoveJournalEvent

    /**
     * One metadata write about to go out. Its result is the next [Changed] for the same field, and
     * one left without a result is only ever settled by reading, never resent.
     */
    data class Changing(val operation: Operation) : MoveJournalEvent

    /** What became of one write. */
    data class Changed(val operation: Operation, val outcome: Outcome) : MoveJournalEvent

    /** The move's final report, on disk before the runner reports it as finished. */
    data class Finished(val report: MoveToHermesReport) : MoveJournalEvent
}

/**
 * A journal write that did not reach the disk. The caller must not act on the event it was
 * appending: an intent that isn't stored cannot be recovered from, so the move pauses instead.
 */
class MoveJournalFailure(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * A journal line that doesn't belong to the plan it is filed under: a broken sequence, a chat or
 * Profile the frozen Review doesn't hold, or a write aimed at another chat. Nothing is done from a
 * damaged journal; the user starts over from a fresh scan, as when the journal is gone.
 */
class MoveJournalDamage(message: String) : Exception(message)

/**
 * One Move's journal (#1216): the frozen Review, and every event written since, in order.
 *
 * The methods are suspending because Android's storage is Room, where an append is a committed
 * row; iOS flushes a file instead. Either way [append] returns only once the line survives a
 * process death, so an intent is never acted on before it can be read back.
 */
interface MoveToHermesJournal {
    /** What Review froze; resume works from this and nothing else. */
    val review: MoveToHermesReview

    /** Every event on disk, oldest first. */
    val events: List<MoveJournalEvent>

    /** The report a `finished` line saved, once the move has one. */
    val finishedReport: MoveToHermesReport?
        get() = events.lastOrNull { it is MoveJournalEvent.Finished }?.let {
            (it as MoveJournalEvent.Finished).report
        }

    /**
     * Appends [event] and returns once it is stored. Throws [MoveJournalFailure] when it isn't;
     * the event is then not in [events] and must not be acted on.
     *
     * Concurrent appends are the caller's normal case — `MoveToHermesReconcile.apply` logs each
     * session's write from its own coroutine — so an implementation numbers and stores one line at
     * a time: iOS gets that from the journal's `@MainActor`, Android from
     * [MoveJournalAppender]'s lock.
     */
    suspend fun append(event: MoveJournalEvent)

    /** Deletes the whole journal: on Done, or when the move never started. */
    suspend fun discard()
}

/** What opening a Move's journal gave. */
sealed interface MoveJournalOpened {
    data class Ready(val journal: MoveToHermesJournal) : MoveJournalOpened

    /** No journal for this pair: a new move, or one whose journal was already discarded. */
    data object Missing : MoveJournalOpened

    /** The plan or a line doesn't decode or doesn't belong to the plan. Start over. */
    data object Damaged : MoveJournalOpened

    /** Written by a newer format, or not readable right now. Kept, never treated as damaged. */
    data object Unreadable : MoveJournalOpened
}

/**
 * Where a Move's journal lives (iOS `MoveToHermesJournal`'s files under Application Support, one
 * folder per pair). Android's implementation is [com.uzairansar.hermex.data.db.MoveJournalDatabase],
 * a dedicated Room database; tests implement this over a map.
 */
interface MoveToHermesJournalStorage {
    /**
     * Writes [review] as a new journal with no events, and returns it. Throws [MoveJournalFailure]
     * when it can't, leaving nothing behind.
     */
    suspend fun create(key: MoveJournalKey, review: MoveToHermesReview): MoveToHermesJournal

    /** Reads the journal at [key], noticing a plan or line that can't be trusted. */
    suspend fun open(key: MoveJournalKey): MoveJournalOpened

    /** Deletes the journal at [key], whatever state it is in. */
    suspend fun discard(key: MoveJournalKey)

    /**
     * Holds [key] for a runner in this process; false when another already does. A second runner
     * over the same journal would replay events the first is still writing.
     */
    fun claim(key: MoveJournalKey): Boolean = MoveJournalClaims.claim(key)

    fun release(key: MoveJournalKey) = MoveJournalClaims.release(key)

    fun isClaimed(key: MoveJournalKey): Boolean = MoveJournalClaims.isClaimed(key)
}

/** The journals a runner in this process holds (iOS `MoveToHermesJournal.claimed`). */
object MoveJournalClaims {
    private val claimed = mutableSetOf<String>()

    @Synchronized
    fun claim(key: MoveJournalKey): Boolean = claimed.add(key.id)

    @Synchronized
    fun release(key: MoveJournalKey) {
        claimed.remove(key.id)
    }

    @Synchronized
    fun isClaimed(key: MoveJournalKey): Boolean = key.id in claimed

    /** Drops every claim; tests only, since claims are otherwise released by their runner. */
    @Synchronized
    fun clear() {
        claimed.clear()
    }
}
