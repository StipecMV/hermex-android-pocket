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
    val hostError: String? = null,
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
    val mapping: Map<String, String> = emptyMap(),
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

/** One row the screen renders: a step, its title and an optional second line. */
data class MoveStepRow(
    val state: MoveStepState,
    val title: String,
    val detail: String? = null,
    /** The number iOS draws inside a current step's glyph. */
    val number: Int? = null,
    /**
     * The count a plural [title]'s `%lld` reads, resolved through the catalogue's plural resource
     * (iOS resolves the same key with `String(localized:)`). Null for a title with no count.
     */
    val quantity: Int? = null,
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
                title = "Signed in to $destination",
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
                title = if (checking.sourceFailed) "Couldn't read $source's chats" else "Read $source's chats",
                detail = if (checking.sourceFailed) {
                    "$source didn't answer. Check that it's running and that you're signed in."
                } else {
                    checking.chats?.let { "$it chats" }
                },
                number = if (checking.signedIn && checking.chats == null && !checking.sourceFailed) 2 else null,
            ),
            MoveStepRow(
                state = when {
                    checking.chats == null || failed -> MoveStepState.Waiting
                    else -> MoveStepState.Waiting
                },
                title = "Checking which are in $destination",
                detail = checking.chats?.let { "Checked ${checking.located} of $it" },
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
                title = "$destination added",
                detail = if (destinationAdded) "Signed in" else null,
                number = if (!destinationAdded) 1 else null,
            ),
            MoveStepRow(
                state = if (index > 0) MoveStepState.Done else MoveStepState.Waiting,
                title = "Applying titles, pins and folders",
                number = number(0),
            ),
            MoveStepRow(
                state = state(1),
                title = "Finishing",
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
                "%lld not copied",
                quantity = report.notCopied.size,
            )
        }
        if (report.changesApplied > 0) {
            rows += MoveStepRow(MoveStepState.Done, "${report.changesApplied} titles, pins and archives applied")
        }
        val notApplied = report.changesNotApplied.size + report.changesRejected.size
        if (notApplied > 0) {
            rows += MoveStepRow(MoveStepState.Attention, "$notApplied titles, pins or folders not applied")
        }
        if (report.notReconciled.isNotEmpty()) {
            rows += MoveStepRow(
                MoveStepState.Attention,
                "${report.notReconciled.size} chats weren't checked for titles, pins, folders or drafts.",
            )
        }
        if (report.changesUnconfirmed.isNotEmpty()) {
            rows += MoveStepRow(
                MoveStepState.Attention,
                "${report.changesUnconfirmed.size} changes couldn't be confirmed",
                "${changeList(report, report.changesUnconfirmed)}. Check them in $destination.",
            )
        }
        if (report.foldersMissing.isNotEmpty()) {
            rows += MoveStepRow(
                MoveStepState.Attention,
                // One folder write per chat, so the count is chats, not folders (iOS 6518fdcf).
                "%lld chats open without a folder",
                "This host doesn’t have a matching folder.",
                quantity = report.chatsMissingFolder,
            )
        }
        if (report.recovered) {
            rows += MoveStepRow(
                MoveStepState.Attention,
                "This move started over, so earlier results are unknown.",
                "Scan again to see what $destination still lacks.",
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
                "This device couldn't save the move's progress, so nothing more was sent.",
            )
        }
        if (snapshot != null) {
            val report = snapshot.report
            val applied = if (snapshot.changesLeft > 0) {
                "${report.changesApplied} applied. ${snapshot.changesLeft} still to send."
            } else {
                "${report.changesApplied} applied."
            }
            rows += MoveStepRow(
                state = if (snapshot.changesLeft + snapshot.unplanned > 0) MoveStepState.Attention else MoveStepState.Done,
                title = "Titles, pins and folders",
                detail = if (snapshot.unplanned > 0) "$applied ${snapshot.unplanned} chats still to check." else applied,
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
    fun couldNotStartReason(failure: MoveStartFailure, source: String): String = when (failure) {
        MoveStartFailure.ALREADY_STARTED -> "A move from $source is already in progress. Resume or finish it first."
        MoveStartFailure.JOURNAL -> "This device couldn't save the move."
    }

    /** Finish-early A2's confirmation, with the counts as they stand (iOS `finishMessage`). */
    fun finishMessage(report: MoveToHermesReport?, destination: String): String {
        if (report == null) return "The move stops retrying."
        val sentences = mutableListOf("The move stops retrying.")
        val notApplied = report.changesNotApplied.size + report.changesRejected.size
        if (notApplied > 0) {
            sentences += "$notApplied titles, pins or folders won't be applied."
        }
        if (report.notReconciled.isNotEmpty()) {
            sentences += "${report.notReconciled.size} chats weren't checked for titles, pins, folders or drafts."
        }
        if (report.changesUnconfirmed.isNotEmpty()) {
            sentences += "${report.changesUnconfirmed.size} changes were sent without a reply, so they may or " +
                "may not be in $destination. They're listed for you to check."
        }
        sentences += "Nothing in $destination is undone."
        return sentences.joinToString(" ")
    }

    /** Up to three changes by chat title, so the user knows which to look at. */
    fun changeList(report: MoveToHermesReport, operations: List<MoveToHermesReconcile.Operation>): String =
        shortList(
            operations.map { operation ->
                val title = report.titles[operation.id] ?: operation.id
                when (operation.change) {
                    is MoveToHermesReconcile.Change.Title -> "Title on “$title”"
                    is MoveToHermesReconcile.Change.Pinned -> "Pin on “$title”"
                    is MoveToHermesReconcile.Change.Folder -> "Folder on “$title”"
                }
            },
        )

    /**
     * Three items joined naturally, or the first three and how many more (iOS `shortList`): only
     * the shown ones are ever formatted.
     */
    fun shortList(items: List<String>): String {
        val shown = items.take(3)
        val joined = when (shown.size) {
            0 -> return ""
            1 -> shown[0]
            2 -> "${shown[0]} and ${shown[1]}"
            else -> "${shown[0]}, ${shown[1]} and ${shown[2]}"
        }
        return if (items.size > 3) "$joined and ${items.size - 3} more" else joined
    }
}
