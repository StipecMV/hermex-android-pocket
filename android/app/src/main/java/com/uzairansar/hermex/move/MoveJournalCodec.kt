package com.uzairansar.hermex.move

import com.uzairansar.hermex.move.MoveToHermesReconcile.Change
import com.uzairansar.hermex.move.MoveToHermesReconcile.Operation
import com.uzairansar.hermex.move.MoveToHermesReconcile.Outcome
import com.uzairansar.hermex.move.MoveToHermesReconcile.Plan
import com.uzairansar.hermex.move.MoveToHermesReconcile.Planned
import com.uzairansar.hermex.move.MoveToHermesReconcile.Target
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A Move's journal, in the form it is stored (#1216): the frozen Review as one JSON document, and
 * one JSON line per event, numbered from 1.
 *
 * The stored shapes are the journal's own, not the domain's, for the reason iOS gives: a line is
 * checked against the plan it belongs to, so a damaged or edited line can never point a write at
 * another chat or Profile. Reading it back:
 *
 * - A line that doesn't decode, breaks the numbering, or names a chat, Profile or write the plan
 *   doesn't allow makes the journal [MoveJournalOpened.Damaged]. Nothing is done from a damaged
 *   journal; the user starts over from a fresh scan.
 * - A plan written by a newer format is [MoveJournalOpened.Unreadable]: it is kept and read again
 *   later, never treated as damaged.
 * - A write logged as `Changing` with no `Changed` after it was in flight when the process died:
 *   it is settled by reading, never resent.
 */
object MoveJournalCodec {
    /** The format this build writes and the newest one it reads. */
    const val VERSION = 1

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        classDiscriminator = "kind"
    }

    /** [review] as the journal's plan document. */
    fun encodeReview(review: MoveToHermesReview): String =
        json.encodeToString(StoredReview.serializer(), stored(review))

    /**
     * The version [text] declares, or null when the document isn't a versioned plan at all. A
     * version above [VERSION] is unreadable rather than damaged, so a downgrade never deletes a
     * journal a newer build may still resume.
     */
    fun reviewVersion(text: String): Int? =
        runCatching { json.decodeFromString(Version.serializer(), text).version }.getOrNull()

    /** The plan document as a Review; throws [MoveJournalDamage] when it doesn't decode. */
    fun decodeReview(text: String): MoveToHermesReview {
        val stored = runCatching { json.decodeFromString(StoredReview.serializer(), text) }
            .getOrElse { throw MoveJournalDamage("The move's plan doesn't decode: ${it.message}") }
        val destinations = stored.profiles.map { it.destination }.toSet()
        val profiles = (stored.hermesProfiles + destinations).toSet()
        for (plan in stored.profiles) {
            if (plan.destination !in profiles) throw MoveJournalDamage("The plan maps to an unlisted Profile.")
        }
        val seen = HashSet<String>()
        val entries = stored.entries.map { entry ->
            if (!seen.add(entry.id)) throw MoveJournalDamage("The plan lists a chat twice.")
            MoveToHermesScan.Entry(chat = entry.chat(), location = entry.location.toDomain())
        }
        return MoveToHermesReview(
            firstMove = stored.firstMove,
            profiles = stored.profiles.map { MoveToHermesProfileMapping(it.source, it.destination) },
            keptOnWebui = stored.keptOnWebui,
            hermesProfiles = stored.hermesProfiles,
            entries = entries,
            onlyProfile = stored.onlyProfile,
            recovering = stored.recovering,
        )
    }

    /** [event] as the journal's next line, [seq] counting from 1. */
    fun encodeEvent(seq: Int, event: MoveJournalEvent): String =
        json.encodeToString(StoredLine.serializer(), StoredLine(seq, stored(event)))

    /**
     * The events [lines] hold, in order, checked against [review]. Throws [MoveJournalDamage] for a
     * broken sequence or a line the plan doesn't allow.
     */
    fun decodeEvents(lines: List<String>, review: MoveToHermesReview): List<MoveJournalEvent> {
        val ids = review.entries.map { it.chat.id }.toSet()
        val profiles = review.journalProfiles
        val chats = review.entries.associate { it.chat.id to it.chat }
        val events = ArrayList<MoveJournalEvent>(lines.size)
        for ((index, line) in lines.withIndex()) {
            val stored = runCatching { json.decodeFromString(StoredLine.serializer(), line) }
                .getOrElse { throw MoveJournalDamage("A journal line doesn't decode: ${it.message}") }
            if (stored.seq != index + 1) {
                throw MoveJournalDamage("The journal's lines are numbered ${stored.seq} at ${index + 1}.")
            }
            val named = when (val event = stored.event) {
                is StoredEvent.Planned -> event.plans.map { plan ->
                    if (chats[plan.id] == null) throw MoveJournalDamage("A plan names a chat the Review doesn't hold.")
                    if (plan.profile != null && plan.profile !in profiles) {
                        throw MoveJournalDamage("A plan names a Profile the Review doesn't hold.")
                    }
                    if (plan.operations.any { it.id != plan.id || it.profile != plan.profile }) {
                        throw MoveJournalDamage("A plan's write is aimed at another chat.")
                    }
                    if (plan.draftSession != null && plan.draftSession != plan.id) {
                        throw MoveJournalDamage("A plan keys a draft by another chat.")
                    }
                    plan.id
                }
                is StoredEvent.Changing -> listOf(event.operation.id).also {
                    if (event.operation.profile !in profiles) throw MoveJournalDamage("A write names a Profile the Review doesn't hold.")
                }
                is StoredEvent.Changed -> listOf(event.operation.id).also {
                    if (event.operation.profile !in profiles) throw MoveJournalDamage("A write names a Profile the Review doesn't hold.")
                }
                is StoredEvent.Finished -> event.report.rejected.map { it.operation.id } +
                    (event.report.changesNotApplied + event.report.changesUnconfirmed +
                        event.report.changesLeftAlone + event.report.foldersMissing).map { it.id } +
                    event.report.notReconciled + event.report.notCopied + event.report.keptOnWebui
            }
            if (!ids.containsAll(named)) throw MoveJournalDamage("A journal line names a chat the Review doesn't hold.")
            events += domain(stored.event, chats)
        }
        return events
    }

    // MARK: Stored shapes

    @Serializable
    private data class Version(val version: Int)

    @Serializable
    private data class StoredReview(
        val version: Int,
        val firstMove: Boolean,
        val recovering: Boolean = false,
        val profiles: List<StoredProfile> = emptyList(),
        val keptOnWebui: List<String> = emptyList(),
        val hermesProfiles: List<String> = emptyList(),
        val entries: List<StoredEntry> = emptyList(),
        val onlyProfile: String? = null,
    )

    @Serializable
    private data class StoredProfile(val source: String, val destination: String)

    @Serializable
    private data class StoredEntry(
        val id: String,
        val profile: String,
        val title: String? = null,
        val messageCount: Int? = null,
        val archived: Boolean = false,
        val pinned: Boolean = false,
        val workspace: String? = null,
        val location: StoredLocation = StoredLocation(),
    ) {
        fun chat() = MoveToHermesSourceChat(
            id = id,
            profile = profile,
            title = title,
            messageCount = messageCount,
            archived = archived,
            pinned = pinned,
            workspace = workspace,
        )
    }

    /**
     * Where the scan put a chat, flattened: `missing`, `present`, `ambiguous`, `unknown`. A
     * destination Profile is only carried by `present`; the other kinds carry the Profiles that
     * matched, if any, for the report's sake.
     */
    @Serializable
    private data class StoredLocation(
        val kind: String = MISSING,
        val profiles: List<String> = emptyList(),
    ) {
        fun toDomain(): MoveToHermesLocation = when (kind) {
            MISSING -> MoveToHermesLocation.Missing
            PRESENT -> profiles.firstOrNull()?.let(MoveToHermesLocation::Present)
                ?: throw MoveJournalDamage("A present chat names no Profile.")
            AMBIGUOUS -> MoveToHermesLocation.Ambiguous(profiles)
            UNKNOWN -> MoveToHermesLocation.Unknown
            else -> throw MoveJournalDamage("A chat's location is not one this build reads.")
        }

        companion object {
            const val MISSING = "missing"
            const val PRESENT = "present"
            const val AMBIGUOUS = "ambiguous"
            const val UNKNOWN = "unknown"

            fun of(location: MoveToHermesLocation): StoredLocation = when (location) {
                MoveToHermesLocation.Missing -> StoredLocation(MISSING)
                is MoveToHermesLocation.Present -> StoredLocation(PRESENT, listOf(location.profile))
                is MoveToHermesLocation.Ambiguous -> StoredLocation(AMBIGUOUS, location.profiles)
                MoveToHermesLocation.Unknown -> StoredLocation(UNKNOWN)
            }
        }
    }

    @Serializable
    private data class StoredLine(val seq: Int, val event: StoredEvent)

    @Serializable
    private sealed interface StoredEvent {
        @Serializable
        @SerialName("planned")
        data class Planned(val plans: List<StoredPlan>) : StoredEvent

        @Serializable
        @SerialName("changing")
        data class Changing(val operation: StoredOperation) : StoredEvent

        @Serializable
        @SerialName("changed")
        data class Changed(val operation: StoredOperation, val outcome: StoredOutcome) : StoredEvent

        @Serializable
        @SerialName("finished")
        data class Finished(val report: StoredReport) : StoredEvent
    }

    /**
     * One chat's plan. A null [profile] is `Planned.Missing`: Hermes no longer has the session, so
     * there is nothing to write and the chat is only listed.
     */
    @Serializable
    private data class StoredPlan(
        val id: String,
        val profile: String? = null,
        val copied: Boolean = false,
        val draftSession: String? = null,
        val operations: List<StoredOperation> = emptyList(),
    )

    @Serializable
    private data class StoredOperation(val id: String, val profile: String, val change: StoredChange)

    @Serializable
    private sealed interface StoredChange {
        @Serializable
        @SerialName("title")
        data class Title(val to: String, val from: String? = null) : StoredChange

        @Serializable
        @SerialName("pinned")
        data class Pinned(val from: Boolean, val to: Boolean) : StoredChange

        @Serializable
        @SerialName("folder")
        data class Folder(val to: String, val from: String? = null) : StoredChange
    }

    @Serializable
    private sealed interface StoredOutcome {
        @Serializable
        @SerialName("applied")
        object Applied : StoredOutcome

        @Serializable
        @SerialName("changed")
        object Changed : StoredOutcome

        @Serializable
        @SerialName("folderMissing")
        object FolderMissing : StoredOutcome

        @Serializable
        @SerialName("missing")
        object Missing : StoredOutcome

        @Serializable
        @SerialName("notSent")
        object NotSent : StoredOutcome

        @Serializable
        @SerialName("uncertain")
        object Uncertain : StoredOutcome

        @Serializable
        @SerialName("rejected")
        data class Rejected(val reason: String) : StoredOutcome
    }

    @Serializable
    private data class StoredReport(
        val finishedEarly: Boolean = false,
        val recovered: Boolean = false,
        val partialScan: Boolean = false,
        val changesApplied: Int = 0,
        val changesNotApplied: List<StoredOperation> = emptyList(),
        val changesUnconfirmed: List<StoredOperation> = emptyList(),
        val changesLeftAlone: List<StoredOperation> = emptyList(),
        val foldersMissing: List<StoredOperation> = emptyList(),
        val rejected: List<StoredRejection> = emptyList(),
        val notReconciled: List<String> = emptyList(),
        val notCopied: List<String> = emptyList(),
        val keptOnWebui: List<String> = emptyList(),
        val titles: Map<String, String> = emptyMap(),
    )

    @Serializable
    private data class StoredRejection(val operation: StoredOperation, val reason: String)

    // MARK: Domain to stored

    private fun stored(review: MoveToHermesReview) = StoredReview(
        version = VERSION,
        firstMove = review.firstMove,
        recovering = review.recovering,
        profiles = review.profiles.map { StoredProfile(it.source, it.destination) },
        keptOnWebui = review.keptOnWebui,
        hermesProfiles = review.hermesProfiles,
        entries = review.entries.map { entry ->
            StoredEntry(
                id = entry.chat.id,
                profile = entry.chat.profile,
                title = entry.chat.title,
                messageCount = entry.chat.messageCount,
                archived = entry.chat.archived,
                pinned = entry.chat.pinned,
                workspace = entry.chat.workspace,
                location = StoredLocation.of(entry.location),
            )
        },
        onlyProfile = review.onlyProfile,
    )

    private fun stored(event: MoveJournalEvent): StoredEvent = when (event) {
        is MoveJournalEvent.Plans -> StoredEvent.Planned(
            event.plans.map { (id, planned) ->
                when (planned) {
                    is Planned.Ready -> StoredPlan(
                        id = id,
                        profile = planned.plan.target.profile,
                        copied = planned.plan.target.copied,
                        draftSession = planned.plan.draftSession,
                        operations = planned.plan.operations.map(::stored),
                    )
                    Planned.Missing -> StoredPlan(id = id)
                    Planned.Unreadable -> throw MoveJournalFailure("An unreadable plan is never journaled.")
                }
            },
        )
        is MoveJournalEvent.Changing -> StoredEvent.Changing(stored(event.operation))
        is MoveJournalEvent.Changed -> StoredEvent.Changed(stored(event.operation), stored(event.outcome))
        is MoveJournalEvent.Finished -> StoredEvent.Finished(stored(event.report))
    }

    private fun stored(operation: Operation) = StoredOperation(
        id = operation.id,
        profile = operation.profile,
        change = when (val change = operation.change) {
            is Change.Title -> StoredChange.Title(to = change.to, from = change.from)
            is Change.Pinned -> StoredChange.Pinned(from = change.from, to = change.to)
            is Change.Folder -> StoredChange.Folder(to = change.to, from = change.from)
        },
    )

    private fun stored(outcome: Outcome): StoredOutcome = when (outcome) {
        Outcome.Applied -> StoredOutcome.Applied
        Outcome.Changed -> StoredOutcome.Changed
        Outcome.FolderMissing -> StoredOutcome.FolderMissing
        Outcome.Missing -> StoredOutcome.Missing
        Outcome.NotSent -> StoredOutcome.NotSent
        Outcome.Uncertain -> StoredOutcome.Uncertain
        is Outcome.Rejected -> StoredOutcome.Rejected(outcome.reason)
    }

    private fun stored(report: MoveToHermesReport) = StoredReport(
        finishedEarly = report.finishedEarly,
        recovered = report.recovered,
        partialScan = report.partialScan,
        changesApplied = report.changesApplied,
        changesNotApplied = report.changesNotApplied.map(::stored),
        changesUnconfirmed = report.changesUnconfirmed.map(::stored),
        changesLeftAlone = report.changesLeftAlone.map(::stored),
        foldersMissing = report.foldersMissing.map(::stored),
        rejected = report.changesRejected.map { StoredRejection(stored(it.operation), it.reason) },
        notReconciled = report.notReconciled,
        notCopied = report.notCopied,
        keptOnWebui = report.keptOnWebui,
        titles = report.titles,
    )

    // MARK: Stored to domain

    private fun domain(event: StoredEvent, chats: Map<String, MoveToHermesSourceChat>): MoveJournalEvent =
        when (event) {
            is StoredEvent.Planned -> MoveJournalEvent.Plans(
                event.plans.associate { plan ->
                    plan.id to when (val profile = plan.profile) {
                        null -> Planned.Missing
                        else -> Planned.Ready(
                            Plan(
                                target = Target(chats.getValue(plan.id), profile, plan.copied),
                                draftSession = plan.draftSession,
                                operations = plan.operations.map(::operation),
                            ),
                        )
                    }
                },
            )
            is StoredEvent.Changing -> MoveJournalEvent.Changing(operation(event.operation))
            is StoredEvent.Changed -> MoveJournalEvent.Changed(operation(event.operation), outcome(event.outcome))
            is StoredEvent.Finished -> MoveJournalEvent.Finished(report(event.report))
        }

    private fun operation(stored: StoredOperation) = Operation(stored.id, stored.profile, change(stored.change))

    private fun change(stored: StoredChange): Change = when (stored) {
        is StoredChange.Title -> Change.Title(from = stored.from, to = stored.to)
        is StoredChange.Pinned -> Change.Pinned(from = stored.from, to = stored.to)
        is StoredChange.Folder -> Change.Folder(from = stored.from, to = stored.to)
    }

    private fun outcome(stored: StoredOutcome): Outcome = when (stored) {
        StoredOutcome.Applied -> Outcome.Applied
        StoredOutcome.Changed -> Outcome.Changed
        StoredOutcome.FolderMissing -> Outcome.FolderMissing
        StoredOutcome.Missing -> Outcome.Missing
        StoredOutcome.NotSent -> Outcome.NotSent
        StoredOutcome.Uncertain -> Outcome.Uncertain
        is StoredOutcome.Rejected -> Outcome.Rejected(stored.reason)
    }

    private fun report(stored: StoredReport) = MoveToHermesReport(
        finishedEarly = stored.finishedEarly,
        recovered = stored.recovered,
        partialScan = stored.partialScan,
        changesApplied = stored.changesApplied,
        changesNotApplied = stored.changesNotApplied.map(::operation),
        changesUnconfirmed = stored.changesUnconfirmed.map(::operation),
        changesLeftAlone = stored.changesLeftAlone.map(::operation),
        foldersMissing = stored.foldersMissing.map(::operation),
        changesRejected = stored.rejected.map { RejectedChange(operation(it.operation), it.reason) },
        notReconciled = stored.notReconciled,
        notCopied = stored.notCopied,
        keptOnWebui = stored.keptOnWebui,
        titles = stored.titles,
    )
}
