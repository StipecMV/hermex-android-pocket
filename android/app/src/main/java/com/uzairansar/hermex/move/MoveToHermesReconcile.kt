package com.uzairansar.hermex.move

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Move to Hermes's reconcile (#1214): fills the titles, pins and folders the import (#1213)
 * leaves out. It never writes over a value Hermes holds, and never resends a change whose result
 * is unknown.
 *
 * The runner drives it in three steps and journals between them:
 * 1. [plan] reads each chat's Hermes row once. That read is the snapshot, and every planned
 *    [Operation] records its field's value there as `from`. The runner saves the plan before
 *    anything is sent.
 * 2. [apply] reads the row again before sending. A field still at `from` is written, after
 *    `willDispatch` records it; one already at `to` counts as applied; anything else changed in
 *    Hermes meanwhile and is left alone.
 * 3. [settle] checks a write whose result never arrived: applied when Hermes holds `to`,
 *    otherwise uncertain and reported, never sent again, even when the field is back at `from`.
 *
 * Titles and folders fill only a field Hermes has empty. A pin is written for a webui chat that is
 * pinned and unpinned in Hermes, whether this Move copied it or Hermes already had it (#562): the
 * webui pin is an explicit choice, while Hermes's `false` is the default an earlier import left.
 * Nothing is ever unpinned — a webui chat that is not pinned leaves Hermes as it is — and a hidden
 * row gets no pin because `pinned: true` would unhide it. Archive state needs no step: the import
 * carries it. Unread state is the host's own and is never moved.
 */
object MoveToHermesReconcile {
    /** The host's title cap, counted in Unicode scalars as its Python `len` counts. */
    const val TITLE_LIMIT = 100

    /** One webui chat in Hermes that reconcile fills: where it is, and whether this Move copied it. */
    data class Target(
        val chat: MoveToHermesSourceChat,
        /** The Hermes Profile holding it. */
        val profile: String,
        /**
         * True for a chat this Move imported; false for one Hermes already had. Kept for the
         * journal and the report; a metadata write no longer depends on it (#562).
         */
        val copied: Boolean,
    )

    /** One field change, with its value in the snapshot (`from`) and the value it writes (`to`). */
    sealed interface Change {
        data class Title(val from: String?, val to: String) : Change
        data class Pinned(val from: Boolean, val to: Boolean) : Change
        data class Folder(val from: String?, val to: String) : Change
    }

    /** One change to one Hermes session, as the journal records it before dispatch. */
    data class Operation(
        val id: String,
        val profile: String,
        val change: Change,
    )

    /** One chat's planned changes, and the session id its Hermes draft is keyed by. */
    data class Plan(
        val target: Target,
        /**
         * The chat's id when the snapshot shows the Hermes Sessions list keys its draft by it: a
         * visible row with no parent. Nil leaves the draft on the webui and reports it.
         */
        val draftSession: String?,
        val operations: List<Operation>,
    )

    /** What reading one chat's snapshot gave. */
    sealed interface Planned {
        data class Ready(val plan: Plan) : Planned

        /** Hermes no longer has the session. */
        data object Missing : Planned

        /** Its row couldn't be read. Nothing was planned or sent, so it can be planned again. */
        data object Unreadable : Planned
    }

    /** What became of one operation. */
    sealed interface Outcome {
        /** Hermes holds the value: written now, already there, or found by [settle]. */
        data object Applied : Outcome

        /** Hermes's value changed after the snapshot, so it was left alone. */
        data object Changed : Outcome

        /** The Hermes host has no such folder (4017). */
        data object FolderMissing : Outcome

        /** Hermes no longer has the session. */
        data object Missing : Outcome

        /** The host refused it and wrote nothing, such as a title still in use after its retry. */
        data class Rejected(val reason: String) : Outcome

        /** Nothing was written. Safe to apply again. */
        data object NotSent : Outcome

        /** Sent, but the result never arrived and Hermes doesn't hold the value. Never resent. */
        data object Uncertain : Outcome
    }

    /** What a webui chat's import did, as the scan and the import report it. */
    sealed interface ImportOutcome {
        data class Imported(val profile: String) : ImportOutcome

        data class AlreadyPresent(val profile: String) : ImportOutcome

        data object Failed : ImportOutcome

        data object Skipped : ImportOutcome
    }

    /**
     * The chats reconcile fills. The first move takes the chats this run imported (`copied`) and
     * every chat Hermes already had; Copy Missing Chats Again takes only the ones it imported, so
     * a later run never re-applies the webui's values over changes made in Hermes.
     */
    fun targets(
        entries: List<MoveToHermesScan.Entry>,
        outcomes: Map<String, ImportOutcome>,
        firstMove: Boolean,
    ): List<Target> = entries.mapNotNull { entry ->
        when (val outcome = outcomes[entry.chat.id]) {
            is ImportOutcome.Imported -> Target(entry.chat, outcome.profile, copied = true)
            is ImportOutcome.AlreadyPresent -> if (firstMove) Target(entry.chat, outcome.profile, copied = false) else null
            null -> when (firstMove) {
                true -> (entry.location as? MoveToHermesLocation.Present)
                    ?.let { Target(entry.chat, it.profile, copied = false) }
                false -> null
            }
            else -> null
        }
    }

    /**
     * Reads each target's Hermes row and plans its changes from that snapshot, keyed by chat id.
     * A chat id repeated in `targets` keeps its first plan.
     */
    suspend fun plan(
        targets: List<Target>,
        transport: MoveToHermesReadTransport,
    ): Map<String, Planned> {
        val planned = MoveToHermesRequests.map(targets) { target ->
            when (val read = transport.snapshot(target.profile, target.chat.id)) {
                is MoveSnapshotRead.Row -> {
                    val row = read.snapshot
                    val keyedByItsOwnId = !row.hidden && row.parent == null
                    Planned.Ready(
                        Plan(
                            target = target,
                            draftSession = if (keyedByItsOwnId) target.chat.id else null,
                            operations = operations(target, row),
                        ),
                    )
                }
                MoveSnapshotRead.Absent -> Planned.Missing
                MoveSnapshotRead.Unreadable -> Planned.Unreadable
            }
        }
        val plans = LinkedHashMap<String, Planned>()
        targets.zip(planned).forEach { (target, plan) -> plans.putIfAbsent(target.chat.id, plan) }
        return plans
    }

    /**
     * The changes `target` needs given its Hermes row. A hidden row gets none: `pinned: true`
     * would unhide it, and nothing lists it.
     */
    fun operations(target: Target, snapshot: MoveSessionSnapshot): List<Operation> {
        if (snapshot.hidden) return emptyList()
        val changes = ArrayList<Change>(3)
        if (snapshot.title == null) {
            fillTitle(target.chat.title)?.let { changes += Change.Title(from = null, to = it) }
        }
        // A webui pin is an explicit choice, so it is written for a chat Hermes already had too
        // (#562); `from = false` is the import's default, and nothing here ever unpins.
        if (target.chat.pinned && !snapshot.pinned) {
            changes += Change.Pinned(from = false, to = true)
        }
        if (snapshot.folder == null) {
            nonEmpty(target.chat.workspace)?.let { changes += Change.Folder(from = null, to = it) }
        }
        return changes.map { Operation(target.chat.id, target.profile, it) }
    }

    /**
     * Sends each of `operations` whose field still holds its `from`, after [willDispatch] records
     * it. Each reads its session's row just before; a session's operations run in order, and at
     * most [MoveToHermesRequests.PER_SERVER] sessions at once. When [willDispatch] throws, nothing
     * more is sent. A title the host says is in use is tried once more with a short id suffix.
     */
    suspend fun apply(
        operations: List<Operation>,
        transport: MoveToHermesReadTransport,
        writes: MoveToHermesWrites,
        willDispatch: suspend (Operation) -> Unit = {},
    ): Map<Operation, Outcome> {
        val stopped = AtomicBoolean(false)
        val groups = sessions(operations)
        val results = MoveToHermesRequests.map(groups) { group ->
            group.map { operation -> send(operation, transport, writes, willDispatch, stopped) }
        }
        val outcomes = LinkedHashMap<Operation, Outcome>()
        groups.flatten().zip(results.flatten()).forEach { (operation, outcome) ->
            outcomes.putIfAbsent(operation, outcome)
        }
        return outcomes
    }

    private suspend fun send(
        operation: Operation,
        transport: MoveToHermesReadTransport,
        writes: MoveToHermesWrites,
        willDispatch: suspend (Operation) -> Unit,
        stopped: AtomicBoolean,
        retried: Boolean = false,
    ): Outcome {
        if (stopped.get() || !currentCoroutineContext().isActive) return Outcome.NotSent
        val row = when (val read = transport.snapshot(operation.profile, operation.id)) {
            is MoveSnapshotRead.Row -> read.snapshot
            MoveSnapshotRead.Absent -> return Outcome.Missing
            MoveSnapshotRead.Unreadable -> return Outcome.NotSent
        }
        // Hidden since planning: `pinned: true` would unhide it, so it is left as Hermes has it.
        if (row.hidden) return Outcome.Changed
        when (state(operation.change, row)) {
            FieldState.TO -> return Outcome.Applied
            FieldState.OTHER -> return Outcome.Changed
            FieldState.FROM -> Unit
        }
        if (stopped.get() || !currentCoroutineContext().isActive) return Outcome.NotSent
        try {
            willDispatch(operation)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            stopped.set(true)
            return Outcome.NotSent
        }
        return try {
            write(operation.change, operation.id, operation.profile, writes)
            Outcome.Applied
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (refusal: MoveWriteFailure.Refused) {
            val change = operation.change
            if (!retried && change is Change.Title && refusal.reason.contains("already in use")) {
                val retry = operation.copy(
                    change = Change.Title(change.from, suffixed(change.to, operation.id)),
                )
                send(retry, transport, writes, willDispatch, stopped, retried = true)
            } else {
                refusalOutcome(refusal)
            }
        } catch (_: MoveWriteFailure.Superseded) {
            Outcome.NotSent
        } catch (failure: MoveWriteFailure.Unsupported) {
            Outcome.Rejected(failure.message ?: "This client cannot write the field yet.")
        } catch (failure: MoveWriteFailure) {
            // A timeout, a rate limit or a lost reply: read once to see whether it landed.
            settle(listOf(operation), transport)[operation] ?: Outcome.Uncertain
        }
    }

    private fun refusalOutcome(refusal: MoveWriteFailure.Refused): Outcome = when (refusal.code) {
        // A refusal the host worded without a code: nothing was written, so its words are the
        // outcome rather than an uncertain one.
        MoveWriteFailure.Refused.NO_CODE -> Outcome.Rejected(refusal.reason)
        4017 -> Outcome.FolderMissing
        4007, 404 -> Outcome.Missing
        in 400..499 -> if (refusal.code == 408 || refusal.code == 429) {
            Outcome.Uncertain
        } else {
            Outcome.Rejected(refusal.reason)
        }
        else -> Outcome.Uncertain
    }

    /**
     * Settles `operations` whose writes went out without a known result: [Outcome.Applied] when
     * Hermes holds `to`, otherwise [Outcome.Uncertain], never sent again. An operation whose row
     * can't be read is left out, to settle later.
     */
    suspend fun settle(
        operations: List<Operation>,
        transport: MoveToHermesReadTransport,
    ): Map<Operation, Outcome> {
        val groups = sessions(operations)
        val results: List<List<Outcome?>> = MoveToHermesRequests.map(groups) { group ->
            val head = group.first()
            when (val read = transport.snapshot(head.profile, head.id)) {
                is MoveSnapshotRead.Row -> group.map { operation ->
                    if (state(operation.change, read.snapshot) == FieldState.TO) Outcome.Applied else Outcome.Uncertain
                }
                MoveSnapshotRead.Absent -> group.map { Outcome.Missing }
                MoveSnapshotRead.Unreadable -> group.map<Operation, Outcome?> { null }
            }
        }
        val settled = LinkedHashMap<Operation, Outcome>()
        groups.flatten().zip(results.flatten()).forEach { (operation, outcome) ->
            if (outcome != null) settled[operation] = outcome
        }
        return settled
    }

    private suspend fun write(change: Change, id: String, profile: String, writes: MoveToHermesWrites) {
        when (change) {
            is Change.Title -> writes.setTitle(profile, id, change.to)
            is Change.Pinned -> writes.setPinned(profile, id, change.to)
            is Change.Folder -> writes.moveToFolder(profile, id, change.to)
        }
    }

    /** `operations` grouped by session, in first-seen order, each group in its given order. */
    private fun sessions(operations: List<Operation>): List<List<Operation>> {
        val order = ArrayList<String>()
        val groups = LinkedHashMap<String, MutableList<Operation>>()
        for (operation in operations) {
            val key = operation.profile + "\u0000" + operation.id
            if (groups[key] == null) order += key
            groups.getOrPut(key) { ArrayList() } += operation
        }
        return order.mapNotNull { groups[it] }
    }

    /** How a snapshot's field compares with an operation's `from` and `to`. */
    enum class FieldState { FROM, TO, OTHER }

    /**
     * Which of an operation's two values `snapshot` holds; a folder compares with its trailing
     * slash trimmed, since the host stores `~/work` for a chat the webui lists as `~/work/`.
     */
    fun state(change: Change, snapshot: MoveSessionSnapshot): FieldState = when (change) {
        is Change.Title -> compare(snapshot.title, change.from, change.to)
        is Change.Pinned -> compare(snapshot.pinned, change.from, change.to)
        is Change.Folder -> compare(
            snapshot.folder?.let(::trimmingSlash),
            change.from?.let(::trimmingSlash),
            trimmingSlash(change.to),
        )
    }

    private fun <Value> compare(current: Value, from: Value, to: Value): FieldState = when {
        current == to -> FieldState.TO
        current == from -> FieldState.FROM
        else -> FieldState.OTHER
    }

    // MARK: Titles

    /**
     * The title the webui chat gives Hermes, cleaned the way the host cleans titles and cut to its
     * cap; null for none or the webui's `Untitled` placeholder.
     */
    fun fillTitle(title: String?): String? {
        val cleaned = sanitized(title) ?: return null
        if (cleaned == "Untitled") return null
        return capped(cleaned, TITLE_LIMIT)
    }

    /**
     * `title` with a short suffix from the session id, `Title (a1b2c3)`, cut so the whole stays
     * under the host's cap. Tried once after the host says a title is in use; a second collision
     * is reported, not retried.
     */
    fun suffixed(title: String, id: String): String {
        val suffix = " (${id.takeLast(6)})"
        val base = capped(title, TITLE_LIMIT - codePointLength(suffix))
        return base.trim() + suffix
    }

    /**
     * The host's cleaning: control and invisible characters dropped, whitespace runs collapsed to
     * one space, ends trimmed; null when nothing is left.
     */
    fun sanitized(title: String?): String? {
        if (title == null) return null
        val scalars = StringBuilder(title.length)
        var pendingSpace = false
        var index = 0
        while (index < title.length) {
            val scalar = title.codePointAt(index)
            index += Character.charCount(scalar)
            if (isDropped(scalar)) continue
            if (isWhitespace(scalar)) {
                pendingSpace = scalars.isNotEmpty()
                continue
            }
            if (pendingSpace) scalars.append(' ')
            pendingSpace = false
            scalars.appendCodePoint(scalar)
        }
        return scalars.toString().ifEmpty { null }
    }

    /** Control and invisible characters the host strips. */
    private fun isDropped(scalar: Int): Boolean = when (scalar) {
        in 0x00..0x08, 0x0B, 0x0C, in 0x0E..0x1F, 0x7F,
        in 0x200B..0x200F, in 0x2028..0x202E, in 0x2060..0x2069, 0xFEFF, in 0xFFF9..0xFFFC,
        -> true
        else -> false
    }

    private fun isWhitespace(scalar: Int): Boolean =
        Character.isWhitespace(scalar) || Character.isSpaceChar(scalar)

    /** `text` cut to `limit` Unicode scalars, never splitting a surrogate pair. */
    fun capped(text: String, limit: Int): String {
        if (codePointLength(text) <= limit) return text
        val end = text.offsetByCodePoints(0, limit.coerceAtLeast(0))
        return text.substring(0, end)
    }

    private fun codePointLength(text: String): Int = text.codePointCount(0, text.length)

    private fun trimmingSlash(path: String): String =
        if (path.length > 1 && path.endsWith("/")) path.dropLast(1) else path

    private fun nonEmpty(text: String?): String? = text?.trim()?.takeIf { it.isNotEmpty() }
}
