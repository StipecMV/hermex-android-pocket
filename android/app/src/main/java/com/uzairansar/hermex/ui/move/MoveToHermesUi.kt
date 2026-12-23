package com.uzairansar.hermex.ui.move

import com.uzairansar.hermex.data.secure.ServerAccount
import com.uzairansar.hermex.move.MovePause
import com.uzairansar.hermex.move.MoveSnapshot
import com.uzairansar.hermex.move.MoveStartFailure
import com.uzairansar.hermex.move.MoveStep
import com.uzairansar.hermex.move.MoveToHermesReconcile
import com.uzairansar.hermex.move.MoveToHermesReport
import java.net.URL

/** Why a checked move can't start (iOS `MoveToHermesModel.Refusal`). */
sealed interface MoveRefusal {
    /** R4: this many of the source's chats are streaming a reply. */
    data class Running(val chats: Int) : MoveRefusal

    /** The source's list couldn't be read, so a running chat can't be ruled out. */
    data object SourceUnreadable : MoveRefusal
}

/** The checking screen's steps (iOS A1b). An error stops the check where it happened. */
data class MoveCheckingUi(
    val signedIn: Boolean = false,
    /** The destination's Profile roster failed, with the connection advice to show. */
    val hostError: MoveCopy? = null,
    /** The source's chats, once its list was read. */
    val chats: Int? = null,
    val located: Int = 0,
    val sourceFailed: Boolean = false,
)

/** One source Profile in Review (iOS M1): where its chats go, and how many there are. */
data class MoveProfileChoiceUi(
    val source: String,
    val chats: Int,
    /** A destination Profile has this name, so it was preselected. */
    val sameName: Boolean,
)

/**
 * Where Review sends one source Profile's chats (iOS `MovedWebuiProfile.Destination`, #562). A
 * Profile is always either sent to a destination Profile the host has, or kept on the source; there
 * is no third state, so once every source Profile has one of these, Apply is usable.
 */
sealed interface MoveProfileDestination {
    /** Sent to the destination Profile named [profile]. */
    data class Hermes(val profile: String) : MoveProfileDestination

    /** Kept on the source: its chats stay there and are not reconciled (iOS `.keepOnWebui`). */
    data object KeepOnWebui : MoveProfileDestination
}

/** The counts Review shows under the current mapping (iOS A2). */
data class MoveReviewCountsUi(
    val present: Int = 0,
    /**
     * Chats only the source has. This move has no copy step, so they aren't copied: the count is
     * what stays on the source, not what iOS's `%lld to copy` promises.
     */
    val notCopied: Int = 0,
    val unchecked: Int = 0,
)

/** Review (iOS A2/M): what the move will do, before it changes anything. */
data class MoveReviewUi(
    val hermesProfiles: List<String> = emptyList(),
    val hermesDefault: String? = null,
    val profiles: List<MoveProfileChoiceUi> = emptyList(),
    val counts: MoveReviewCountsUi = MoveReviewCountsUi(),
    val onlyProfile: String? = null,
    /** The journal this Review came from, so Move resumes it instead of starting over. */
    val isRepeat: Boolean = false,
)

/** What the screen shows; the Android counterpart of `MoveToHermesModel.Screen`. */
sealed interface MoveToHermesScreen {
    data object Loading : MoveToHermesScreen

    data object ChooseHost : MoveToHermesScreen

    data object Checking : MoveToHermesScreen

    data class Refused(val refusal: MoveRefusal) : MoveToHermesScreen

    data object Review : MoveToHermesScreen

    data class Progress(val step: MoveStep?) : MoveToHermesScreen

    data class Paused(val pause: MovePause) : MoveToHermesScreen

    data class Finished(val report: MoveToHermesReport) : MoveToHermesScreen

    /** Nothing was committed or changed. */
    data class CouldNotStart(val failure: MoveStartFailure) : MoveToHermesScreen
}

/** The screen's whole state (#147). */
data class MoveToHermesUiState(
    val source: ServerAccount,
    /** Every configured Hermes host, in registry order (iOS D's list without the sign-in row). */
    val destinations: List<ServerAccount> = emptyList(),
    val destination: ServerAccount? = null,
    val screen: MoveToHermesScreen = MoveToHermesScreen.Loading,
    val checking: MoveCheckingUi = MoveCheckingUi(),
    val review: MoveReviewUi? = null,
    /** The destination Profile each source Profile's chats go to; one without an entry is unchosen. */
    val mapping: Map<String, MoveProfileDestination> = emptyMap(),
    /** The paused move's counts (iOS finish-early A1), read after each pass. */
    val snapshot: MoveSnapshot? = null,
    /** The source server is no longer in the registry. */
    val sourceRemoved: Boolean = false,
)

/** One step's glyph: done, current (numbered), waiting, needing attention or failed. */
enum class MoveStepState {
    Done,
    Waiting,
    Attention,
    Failed,
    ;
}

/** Whether the screen's top bar offers a way out, and what it says. */
enum class MoveToolbarAction {
    /** iOS's Cancel: nothing has been changed yet. */
    Cancel,

    /** iOS's Close: a paused move keeps its journal for Resume. */
    Close,
}

/**
 * One piece of Move copy: a catalogue key with the values its `%@` / `%lld` placeholders read in
 * order (iOS `String(localized: "\(count) … \(name)")` interpolation), or pieces the screen joins
 * (#393). Keeping the template and its values apart lets the pure presentation functions be
 * asserted without a device, and the composable resolve them in the active locale.
 */
sealed interface MoveCopy {
    /** A catalogue key; [quantity] fills a leading plural `%lld`, then [arguments] fill the rest. */
    data class Key(
        val template: String,
        val arguments: List<Any?> = emptyList(),
        val quantity: Int? = null,
    ) : MoveCopy

    /** Pieces joined with [separator]. */
    data class Joined(val pieces: List<MoveCopy>, val separator: String = ", ") : MoveCopy

    /** Up to three pieces joined as a list in the active locale (iOS `ListFormatter`). */
    data class ListJoin(val pieces: List<MoveCopy>) : MoveCopy

    companion object {
        /** A sentence key with no placeholders. */
        fun plain(template: String): MoveCopy = Key(template)

        /** A key whose placeholders read [arguments] in order. */
        fun format(template: String, vararg arguments: Any?): MoveCopy = Key(template, arguments.toList())

        /** A plural key whose leading `%lld` reads [quantity], the rest [arguments]. */
        fun plural(template: String, quantity: Int, vararg arguments: Any?): MoveCopy =
            Key(template, arguments.toList(), quantity)
    }
}

/** One row the screen renders: a step, its title and an optional second line. */
data class MoveStepRow(
    val state: MoveStepState,
    val title: MoveCopy,
    val detail: MoveCopy? = null,
    /** The number iOS draws inside a current step's glyph. */
    val number: Int? = null,
)

/**
 * The screen's copy and rows, as pure functions of its state (#147): the state mapping the issue's
 * test covers. Every string here is an English catalogue key the composable resolves, so a row can
 * be asserted without a device.
 */
object MoveToHermesPresentation {

    /** A server's name as Settings shows it (iOS `MoveToHermesModel.name`). */
    fun name(server: ServerAccount): String =
        server.displayName.trim().ifEmpty {
            runCatching { URL(server.urlString).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: server.urlString
        }

    /** The screen's title (iOS `MoveToHermesSheet.title`). */
    fun title(screen: MoveToHermesScreen): String = when (screen) {
        MoveToHermesScreen.Loading -> ""
        MoveToHermesScreen.ChooseHost -> "Which Hermes host?"
        MoveToHermesScreen.Checking -> "Checking"
        is MoveToHermesScreen.Refused -> ""
        MoveToHermesScreen.Review -> "Review"
        is MoveToHermesScreen.Progress -> "Moving"
        is MoveToHermesScreen.Paused -> "Move Paused"
        is MoveToHermesScreen.Finished ->
            if (screen.report.finishedEarly) "Finished Early" else "Moved"
        is MoveToHermesScreen.CouldNotStart -> ""
    }

    /** The top bar's action, or null when the body carries its own (iOS `toolbar`). */
    fun toolbarAction(screen: MoveToHermesScreen): MoveToolbarAction? = when (screen) {
        MoveToHermesScreen.ChooseHost, MoveToHermesScreen.Checking, MoveToHermesScreen.Review,
        is MoveToHermesScreen.Refused,
        -> MoveToolbarAction.Cancel
        is MoveToHermesScreen.Paused -> MoveToolbarAction.Close
        MoveToHermesScreen.Loading, is MoveToHermesScreen.Progress,
        is MoveToHermesScreen.Finished, is MoveToHermesScreen.CouldNotStart,
        -> null
    }

    /** A1b's three steps, with the error the check stopped on. */
    fun checkingRows(checking: MoveCheckingUi, source: String, destination: String): List<MoveStepRow> {
        val failed = checking.hostError != null || checking.sourceFailed
        return listOf(
            MoveStepRow(
                state = when {
                    checking.signedIn -> MoveStepState.Done
                    checking.hostError != null -> MoveStepState.Failed
                    else -> MoveStepState.Waiting
                },
                title = MoveCopy.format("Signed in to %@", destination),
                detail = checking.hostError,
                number = if (!checking.signedIn && checking.hostError == null) 1 else null,
            ),
            MoveStepRow(
                state = when {
                    checking.sourceFailed -> MoveStepState.Failed
                    checking.chats != null -> MoveStepState.Done
                    checking.signedIn -> MoveStepState.Waiting
                    else -> MoveStepState.Waiting
                },
                title = if (checking.sourceFailed) {
                    MoveCopy.format("Couldn’t read %@’s chats", source)
                } else {
                    MoveCopy.format("Read %@’s chats", source)
                },
                detail = if (checking.sourceFailed) {
                    MoveCopy.format("%@ didn’t answer. Check that it’s running and that you’re signed in.", source)
                } else {
                    checking.chats?.let { MoveCopy.plural("%lld chats", it) }
                },
                number = if (checking.signedIn && checking.chats == null && !checking.sourceFailed) 2 else null,
            ),
            MoveStepRow(
                state = when {
                    checking.chats == null || failed -> MoveStepState.Waiting
                    else -> MoveStepState.Waiting
                },
                title = MoveCopy.format("Checking which are in %@", destination),
                detail = checking.chats?.let { MoveCopy.format("Checked %lld of %lld", checking.located, it) },
                number = if (checking.chats != null && !failed) 3 else null,
            ),
        )
    }

    /** A3's steps: the destination is added, then the reconcile and its finish. */
    fun progressRows(step: MoveStep?, destination: String, destinationAdded: Boolean): List<MoveStepRow> {
        val index = when (step) {
            MoveStep.RECONCILING -> 0
            MoveStep.FINISHING -> 1
            null -> -1
        }
        fun state(position: Int): MoveStepState = when {
            position < index -> MoveStepState.Done
            else -> MoveStepState.Waiting
        }
        fun number(position: Int): Int? = if (position == index) position + 2 else null
        return listOf(
            MoveStepRow(
                state = if (destinationAdded) MoveStepState.Done else MoveStepState.Waiting,
                title = MoveCopy.format("%@ added", destination),
                detail = if (destinationAdded) MoveCopy.plain("Signed in") else null,
                number = if (!destinationAdded) 1 else null,
            ),
            MoveStepRow(
                state = if (index > 0) MoveStepState.Done else MoveStepState.Waiting,
                title = MoveCopy.plain("Applying titles, pins and folders"),
                number = number(0),
            ),
            MoveStepRow(
                state = state(1),
                title = MoveCopy.plain("Finishing"),
                number = number(1),
            ),
        )
    }

    /** A4's report rows: what was applied, what wasn't, and what needs a look. */
    fun reportRows(report: MoveToHermesReport, destination: String): List<MoveStepRow> {
        val rows = ArrayList<MoveStepRow>()
        if (report.notCopied.isNotEmpty()) {
            // iOS imports these chats (`WebuiSessionTransfer.swift:307`) and lists them as staying
            // when the copy fails; Android has no import, so every one of them stays (issue #204).
            rows += MoveStepRow(
                MoveStepState.Attention,
                MoveCopy.plural("%lld not copied", report.notCopied.size),
            )
        }
        if (report.keptOnWebui.isNotEmpty()) {
            // Chats in Profiles the user kept on the source (iOS `keptOnWebui`, #562).
            rows += MoveStepRow(
                MoveStepState.Attention,
                MoveCopy.plural("%lld kept there", report.keptOnWebui.size),
            )
        }
        if (report.changesApplied > 0) {
            rows += MoveStepRow(
                MoveStepState.Done,
                MoveCopy.plural("%lld titles, pins and archives applied", report.changesApplied),
            )
        }
        val notApplied = report.changesNotApplied.size + report.changesRejected.size
        if (notApplied > 0) {
            rows += MoveStepRow(
                MoveStepState.Attention,
                MoveCopy.plural("%lld titles, pins or folders not applied", notApplied),
            )
        }
        if (report.notReconciled.isNotEmpty()) {
            rows += MoveStepRow(
                MoveStepState.Attention,
                MoveCopy.plural(
                    "%lld chats weren’t checked for titles, pins, folders or drafts.",
                    report.notReconciled.size,
                ),
            )
        }
        if (report.changesUnconfirmed.isNotEmpty()) {
            rows += MoveStepRow(
                MoveStepState.Attention,
                MoveCopy.plural("%lld changes couldn’t be confirmed", report.changesUnconfirmed.size),
                MoveCopy.format("%@. Check them in %@.", changeList(report, report.changesUnconfirmed), destination),
            )
        }
        if (report.foldersMissing.isNotEmpty()) {
            rows += MoveStepRow(
                MoveStepState.Attention,
                // One folder write per chat, so the count is chats, not folders (iOS 6518fdcf).
                MoveCopy.plural("%lld chats open without a folder", report.chatsMissingFolder),
                MoveCopy.plain("This host doesn’t have a matching folder."),
            )
        }
        if (report.recovered) {
            rows += MoveStepRow(
                MoveStepState.Attention,
                MoveCopy.format(
                    "The record of what was sent can’t be trusted, so nothing more will be sent from it. " +
                        "Scan again to see what %@ still lacks.",
                    destination,
                ),
            )
        }
        return rows
    }

    /** The paused move's counts (iOS `pausedDetails`), without the copy and draft steps Android has no port for. */
    fun pausedRows(pause: MovePause, snapshot: MoveSnapshot?, destination: String): List<MoveStepRow> {
        val rows = ArrayList<MoveStepRow>()
        if (pause == MovePause.SaveFailed) {
            rows += MoveStepRow(
                MoveStepState.Failed,
                MoveCopy.plain("This device couldn’t save the move’s progress, so nothing more was sent."),
            )
        }
        if (snapshot != null) {
            val report = snapshot.report
            val applied = if (snapshot.changesLeft > 0) {
                MoveCopy.format("%lld applied. %lld still to send.", report.changesApplied, snapshot.changesLeft)
            } else {
                MoveCopy.format("%lld applied.", report.changesApplied)
            }
            rows += MoveStepRow(
                state = if (snapshot.changesLeft + snapshot.unplanned > 0) MoveStepState.Attention else MoveStepState.Done,
                title = MoveCopy.plain("Titles, pins and folders"),
                detail = if (snapshot.unplanned > 0) {
                    MoveCopy.Joined(
                        listOf(applied, MoveCopy.plural("%lld chats still to check.", snapshot.unplanned)),
                        separator = " ",
                    )
                } else {
                    applied
                },
            )
        }
        return rows
    }

    /** The sentence under a paused move's rows (iOS 3A). */
    fun pausedLine(pause: MovePause): String = when (pause) {
        MovePause.SaveFailed -> "Free up some storage, then Resume."
        else -> "Some work didn't finish. Resume tries it again. Changes it can't confirm are listed, not sent again."
    }

    /** Why nothing started (iOS `couldNotStart`). */
    fun couldNotStartReason(failure: MoveStartFailure, source: String): MoveCopy = when (failure) {
        MoveStartFailure.ALREADY_STARTED ->
            MoveCopy.format("A move from %@ is already in progress. Resume or finish it first.", source)
        MoveStartFailure.JOURNAL -> MoveCopy.plain("This device couldn’t save the move.")
    }

    /** Finish-early A2's confirmation, with the counts as they stand (iOS `finishMessage`). */
    fun finishMessage(report: MoveToHermesReport?, destination: String): List<MoveCopy> {
        if (report == null) return listOf(MoveCopy.plain("The move stops retrying."))
        val sentences = mutableListOf(MoveCopy.plain("The move stops retrying."))
        val notApplied = report.changesNotApplied.size + report.changesRejected.size
        if (notApplied > 0) {
            sentences += MoveCopy.plural("%lld titles, pins or folders won’t be applied.", notApplied)
        }
        if (report.notReconciled.isNotEmpty()) {
            sentences += MoveCopy.plural(
                "%lld chats weren’t checked for titles, pins, folders or drafts.",
                report.notReconciled.size,
            )
        }
        if (report.changesUnconfirmed.isNotEmpty()) {
            sentences += MoveCopy.format(
                "%lld chats were sent without a reply, so they may or may not be in %@. " +
                    "They’re listed for you to check.",
                report.changesUnconfirmed.size,
                destination,
            )
        }
        sentences += MoveCopy.format(
            "Nothing in %@ is undone. Copy Missing Chats Again can later copy chats %@ still lacks, with " +
                "their titles, pins and drafts. It can’t finish the titles, pins, folders or drafts left " +
                "undone for chats already in %@.",
            destination,
            destination,
            destination,
        )
        return sentences
    }

    /** Up to three changes by chat title, so the user knows which to look at (iOS `changeList`). */
    fun changeList(report: MoveToHermesReport, operations: List<MoveToHermesReconcile.Operation>): MoveCopy =
        shortList(
            operations.map { operation ->
                val title = report.titles[operation.id] ?: operation.id
                when (operation.change) {
                    is MoveToHermesReconcile.Change.Title -> MoveCopy.format("Title on “%@”", title)
                    is MoveToHermesReconcile.Change.Pinned -> MoveCopy.format("Pin on “%@”", title)
                    is MoveToHermesReconcile.Change.Folder -> MoveCopy.format("Folder on “%@”", title)
                }
            },
        )

    /**
     * Three items joined as a list in the active locale, or the first three joined with commas and
     * how many more (iOS `shortList`): only the shown ones are ever formatted.
     */
    fun shortList(items: List<MoveCopy>): MoveCopy {
        if (items.isEmpty()) return MoveCopy.plain("")
        val shown = items.take(3)
        return if (items.size > 3) {
            MoveCopy.Key("%@ and %lld more", listOf(MoveCopy.Joined(shown)), items.size - 3)
        } else {
            MoveCopy.ListJoin(shown)
        }
    }
}
