package com.uzairansar.hermex.move

import com.uzairansar.hermex.move.MoveToHermesReconcile.Change
import com.uzairansar.hermex.move.MoveToHermesReconcile.Operation
import com.uzairansar.hermex.move.MoveToHermesReconcile.Outcome
import com.uzairansar.hermex.move.MoveToHermesReconcile.Plan
import com.uzairansar.hermex.move.MoveToHermesReconcile.Planned
import com.uzairansar.hermex.move.MoveToHermesReconcile.Target

/**
 * A Move's report (#1216): what became of the metadata writes it planned, by what it could confirm.
 *
 * Being in Hermes and having been changed by this move are separate facts, and each write lands in
 * exactly one of the lists below. Android has no copy or draft step yet, so the chats the source
 * has and Hermes doesn't are reported as [notCopied] rather than `copied`/`alreadyThere`, and the
 * drafts aren't here: the runner that would fill them is not ported (see
 * `docs/porting/decisions.md` § F8).
 */
data class MoveToHermesReport(
    /** The user chose Finish with What's Done while work was left. */
    val finishedEarly: Boolean = false,
    /** This run started over a lost or damaged journal, so earlier results are unknown. */
    val recovered: Boolean = false,
    /** The source listed only one Profile, so the others weren't scanned. */
    val partialScan: Boolean = false,
    /** Writes Hermes confirmed: written now, already there, or found by a settle read. */
    val changesApplied: Int = 0,
    /** Never sent: the move finished first, or the session was gone. */
    val changesNotApplied: List<Operation> = emptyList(),
    /** Sent with no reply, and Hermes doesn't show the value. Never sent again. */
    val changesUnconfirmed: List<Operation> = emptyList(),
    /** Hermes's value changed after planning, so it was left as it is. */
    val changesLeftAlone: List<Operation> = emptyList(),
    /** The host has no matching folder (4017), one entry per chat. */
    val foldersMissing: List<Operation> = emptyList(),
    /** Refused by the host, with its reason. */
    val changesRejected: List<RejectedChange> = emptyList(),
    /** Chats in Hermes whose row couldn't be read, so nothing was planned for them. */
    val notReconciled: List<String> = emptyList(),
    /**
     * Chats the source listed that Hermes doesn't hold. This move has no copy step, so they stay on
     * the source: iOS imports them (`WebuiSessionTransfer.swift:307`), Android never does.
     */
    val notCopied: List<String> = emptyList(),
    /**
     * Chats in Profiles the user chose to keep on the webui (iOS `report.keptOnWebui`, #562). They
     * stay on the source by choice, rather than because this build cannot copy them.
     */
    val keptOnWebui: List<String> = emptyList(),
    /** The source titles of the chats named above, so the report reads without the journal. */
    val titles: Map<String, String> = emptyMap(),
) {
    /**
     * The chats whose folder Hermes doesn't have. The report counts chats, not folders: a chat
     * plans at most one folder write, and two chats with the same folder are two chats (#6518).
     */
    val chatsMissingFolder: Int
        get() = foldersMissing.map { it.id }.distinct().size
}

/** One write the host refused, and the host's own words for why. */
data class RejectedChange(
    val operation: Operation,
    val reason: String,
)

/**
 * A Move's progress, folded from its frozen Review and its journal (#1216). Recomputed whenever the
 * runner needs it, so the journal is the only state.
 *
 * The fold is deliberately last-wins per change field: a write logged as [MoveJournalEvent.Changing]
 * and then settled by a later [MoveJournalEvent.Changed] is no longer in flight, and a retried title
 * (the suffixed one) replaces the title the plan held while keeping the same [ChangeKey].
 */
class MoveToHermesProgress(
    val review: MoveToHermesReview,
    events: List<MoveJournalEvent>,
) {
    /**
     * A write's field, which stays the same when a title is retried with a suffix: the id, the
     * destination Profile, and which of the three fields it is.
     */
    data class ChangeKey(val id: String, val profile: String, val field: Int) {
        companion object {
            const val TITLE = 0
            const val PINNED = 1
            const val FOLDER = 2

            fun of(operation: Operation): ChangeKey = ChangeKey(
                id = operation.id,
                profile = operation.profile,
                field = when (operation.change) {
                    is Change.Title -> TITLE
                    is Change.Pinned -> PINNED
                    is Change.Folder -> FOLDER
                },
            )
        }
    }

    private val plans = LinkedHashMap<String, Planned>()

    /** Writes logged as sent with no outcome: settled by reading, never resent. */
    private val inFlight = LinkedHashMap<ChangeKey, Operation>()

    /** The outcome logged for each field. */
    private val changes = LinkedHashMap<ChangeKey, Outcome>()

    /** The write each outcome is for, which is the suffixed title after a collision retry. */
    private val changed = LinkedHashMap<ChangeKey, Operation>()

    /** The report a `finished` line saved. */
    var finished: MoveToHermesReport? = null
        private set

    init {
        events.forEach(::apply)
    }

    private fun apply(event: MoveJournalEvent) {
        when (event) {
            is MoveJournalEvent.Plans -> event.plans.forEach { (id, planned) -> plans[id] = planned }
            is MoveJournalEvent.Changing -> inFlight[ChangeKey.of(event.operation)] = event.operation
            is MoveJournalEvent.Changed -> {
                val key = ChangeKey.of(event.operation)
                inFlight.remove(key)
                changes[key] = event.outcome
                changed[key] = event.operation
            }
            is MoveJournalEvent.Finished -> finished = event.report
        }
    }

    /** The writes logged as sent, which only a read may settle. */
    val inFlightOperations: List<Operation>
        get() = inFlight.values.toList()

    /** Every plan that is a real plan, in chat-id order; a missing session has none. */
    val planned: List<Plan>
        get() = plans.values.filterIsInstance<Planned.Ready>().map { it.plan }.sortedBy { it.target.chat.id }

    /**
     * The chats reconcile fills, from the mapping only. The journal holds no import outcomes yet,
     * so a first move takes the chats the scan found in Hermes and a repeat move takes none: its
     * chats come from the import step, which Android has not ported. A Profile the user kept on
     * the webui is never targeted, so none of its chats is written to (iOS `targets`, #562).
     */
    val targets: List<Target>
        get() = MoveToHermesReconcile.targets(
            review.entries.filter { review.destination(it.chat) != null },
            emptyMap(),
            review.firstMove,
        )

    /** Chats in Hermes whose titles, pins and folders aren't planned yet. */
    val unplannedTargets: List<Target>
        get() = targets.filter { plans[it.chat.id] == null }

    /** Planned writes never sent, or not sent last time, in plan order. */
    val operationsToApply: List<Operation>
        get() = planned.flatMap { it.operations }.filter { operation ->
            val key = ChangeKey.of(operation)
            if (inFlight.containsKey(key)) return@filter false
            when (changes[key]) {
                null, Outcome.NotSent -> true
                else -> false
            }
        }

    /** Whether Resume has anything left to try. */
    val hasWorkLeft: Boolean
        get() = unplannedTargets.isNotEmpty() || inFlight.isNotEmpty() || operationsToApply.isNotEmpty()

    /**
     * The report as things stand. Work left becomes what it is at a stop: a write never sent is not
     * applied, and a write sent with no reply is unconfirmed.
     */
    fun report(finishedEarly: Boolean = false): MoveToHermesReport {
        val applied = ArrayList<Operation>()
        val notApplied = ArrayList<Operation>()
        val unconfirmed = ArrayList<Operation>()
        val leftAlone = ArrayList<Operation>()
        val foldersMissing = ArrayList<Operation>()
        val rejected = ArrayList<RejectedChange>()
        for (plan in planned) {
            for (operation in plan.operations) {
                val key = ChangeKey.of(operation)
                val sent = inFlight[key]
                if (sent != null) {
                    unconfirmed += sent
                    continue
                }
                val attempted = changed[key] ?: operation
                when (val outcome = changes[key]) {
                    Outcome.Applied -> applied += attempted
                    Outcome.Changed -> leftAlone += attempted
                    Outcome.FolderMissing -> foldersMissing += attempted
                    Outcome.Uncertain -> unconfirmed += attempted
                    is Outcome.Rejected -> rejected += RejectedChange(attempted, outcome.reason)
                    Outcome.Missing, Outcome.NotSent, null -> notApplied += attempted
                }
            }
        }
        val notReconciled = unplannedTargets.map { it.chat.id }
        // A chat the scan found only on the source is never written here: Android has no import
        // step, so it is reported as staying where it is instead of silently dropped.
        val notCopied = review.entries
            .filter { it.location == MoveToHermesLocation.Missing && review.destination(it.chat) != null }
            .map { it.chat.id }
        // A Profile kept on the webui keeps its missing chats there by choice (iOS `keptOnWebui`).
        val kept = review.entries
            .filter {
                it.location == MoveToHermesLocation.Missing && review.keptOnWebui.contains(it.chat.profile)
            }
            .map { it.chat.id }
        val named = (notApplied + unconfirmed + leftAlone + foldersMissing + rejected.map { it.operation } + applied)
            .map { it.id } + notReconciled + notCopied + kept
        val titles = LinkedHashMap<String, String>()
        for (entry in review.entries) {
            if (entry.chat.id in named) entry.chat.title?.let { titles[entry.chat.id] = it }
        }
        return MoveToHermesReport(
            finishedEarly = finishedEarly,
            recovered = review.recovering,
            partialScan = review.onlyProfile != null,
            changesApplied = applied.size,
            changesNotApplied = notApplied,
            changesUnconfirmed = unconfirmed,
            changesLeftAlone = leftAlone,
            foldersMissing = foldersMissing,
            changesRejected = rejected,
            notReconciled = notReconciled,
            notCopied = notCopied,
            keptOnWebui = kept,
            titles = titles,
        )
    }
}
