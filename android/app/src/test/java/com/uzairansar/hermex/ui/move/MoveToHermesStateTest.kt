package com.uzairansar.hermex.ui.move

import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.move.MovePause
import com.uzairansar.hermex.move.MoveSnapshot
import com.uzairansar.hermex.move.MoveStartFailure
import com.uzairansar.hermex.move.MoveStep
import com.uzairansar.hermex.move.MoveToHermesLocation
import com.uzairansar.hermex.move.MoveToHermesProfileMapping
import com.uzairansar.hermex.move.MoveToHermesProgress
import com.uzairansar.hermex.move.MoveToHermesReconcile.Change
import com.uzairansar.hermex.move.MoveToHermesReconcile.Operation
import com.uzairansar.hermex.move.MoveToHermesReport
import com.uzairansar.hermex.move.MoveToHermesReview
import com.uzairansar.hermex.move.MoveToHermesScan
import com.uzairansar.hermex.move.MoveToHermesSourceChat
import com.uzairansar.hermex.move.RejectedChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Move screen's states as iOS `MoveToHermesModel.Screen` and `MoveToHermesView.swift` render
 * them (#147): the title and toolbar each screen picks (D, A1b, R, A2, A3, A4, 3A, 4C), the step
 * glyphs the checking, progress, report and paused bodies show, and the copy those bodies carry.
 * Every string is asserted as the catalogue key the composable resolves, so no device is needed.
 */
class MoveToHermesStateTest {

    private val destination = testServer("https://hermes.example", "Hermes", ServerKind.Dashboard)

    // MARK: Title and toolbar (iOS `title`, `toolbar`)

    @Test
    fun `the title names each screen as iOS does`() {
        assertEquals("", MoveToHermesPresentation.title(MoveToHermesScreen.Loading))
        assertEquals("Which Hermes host?", MoveToHermesPresentation.title(MoveToHermesScreen.ChooseHost))
        assertEquals("Checking", MoveToHermesPresentation.title(MoveToHermesScreen.Checking))
        assertEquals("", MoveToHermesPresentation.title(MoveToHermesScreen.Refused(MoveRefusal.Running(1))))
        assertEquals("Review", MoveToHermesPresentation.title(MoveToHermesScreen.Review))
        assertEquals("Moving", MoveToHermesPresentation.title(MoveToHermesScreen.Progress(MoveStep.RECONCILING)))
        assertEquals("Move Paused", MoveToHermesPresentation.title(MoveToHermesScreen.Paused(MovePause.WorkLeft)))
        assertEquals("Moved", MoveToHermesPresentation.title(MoveToHermesScreen.Finished(MoveToHermesReport())))
        assertEquals(
            "Finished Early",
            MoveToHermesPresentation.title(MoveToHermesScreen.Finished(MoveToHermesReport(finishedEarly = true))),
        )
        assertEquals("", MoveToHermesPresentation.title(MoveToHermesScreen.CouldNotStart(MoveStartFailure.JOURNAL)))
    }

    @Test
    fun `cancel leads before a move and close once it is paused`() {
        assertEquals(MoveToolbarAction.Cancel, MoveToHermesPresentation.toolbarAction(MoveToHermesScreen.ChooseHost))
        assertEquals(MoveToolbarAction.Cancel, MoveToHermesPresentation.toolbarAction(MoveToHermesScreen.Checking))
        assertEquals(MoveToolbarAction.Cancel, MoveToHermesPresentation.toolbarAction(MoveToHermesScreen.Review))
        assertEquals(
            MoveToolbarAction.Cancel,
            MoveToHermesPresentation.toolbarAction(MoveToHermesScreen.Refused(MoveRefusal.SourceUnreadable)),
        )
        assertEquals(MoveToolbarAction.Close, MoveToHermesPresentation.toolbarAction(MoveToHermesScreen.Paused(MovePause.WorkLeft)))
        assertEquals(MoveToolbarAction.Close, MoveToHermesPresentation.toolbarAction(MoveToHermesScreen.Paused(MovePause.Damaged)))
        // The report's Done is its first button, so the top bar shows nothing (iOS 5A).
        assertEquals(null, MoveToHermesPresentation.toolbarAction(MoveToHermesScreen.Loading))
        assertEquals(null, MoveToHermesPresentation.toolbarAction(MoveToHermesScreen.Progress(null)))
        assertEquals(null, MoveToHermesPresentation.toolbarAction(MoveToHermesScreen.Finished(MoveToHermesReport())))
        assertEquals(
            null,
            MoveToHermesPresentation.toolbarAction(MoveToHermesScreen.CouldNotStart(MoveStartFailure.ALREADY_STARTED)),
        )
    }

    // MARK: A1b checking

    @Test
    fun `checking starts on the sign-in step and numbers it`() {
        val rows = MoveToHermesPresentation.checkingRows(MoveCheckingUi(), "WebUI", "Hermes")

        assertEquals(
            listOf(
                MoveStepRow(MoveStepState.Waiting, fmt("Signed in to %@", "Hermes"), null, number = 1),
                MoveStepRow(MoveStepState.Waiting, fmt("Read %@’s chats", "WebUI"), null, number = null),
                MoveStepRow(MoveStepState.Waiting, fmt("Checking which are in %@", "Hermes"), null, number = null),
            ),
            rows,
        )
    }

    @Test
    fun `a signed-in host moves the check on to reading the source`() {
        val rows = MoveToHermesPresentation.checkingRows(MoveCheckingUi(signedIn = true), "WebUI", "Hermes")

        assertEquals(
            listOf(
                MoveStepRow(MoveStepState.Done, fmt("Signed in to %@", "Hermes"), null, number = null),
                MoveStepRow(MoveStepState.Waiting, fmt("Read %@’s chats", "WebUI"), null, number = 2),
                MoveStepRow(MoveStepState.Waiting, fmt("Checking which are in %@", "Hermes"), null, number = null),
            ),
            rows,
        )
    }

    @Test
    fun `a host error stops the check on its first step`() {
        val rows = MoveToHermesPresentation.checkingRows(
            MoveCheckingUi(hostError = MoveCopy.Key("Check the address.")),
            "WebUI",
            "Hermes",
        )

        assertEquals(
            listOf(
                MoveStepRow(MoveStepState.Failed, fmt("Signed in to %@", "Hermes"), MoveCopy.Key("Check the address."), number = null),
                MoveStepRow(MoveStepState.Waiting, fmt("Read %@’s chats", "WebUI"), null, number = null),
                MoveStepRow(MoveStepState.Waiting, fmt("Checking which are in %@", "Hermes"), null, number = null),
            ),
            rows,
        )
    }

    @Test
    fun `read chats done numbers the located step`() {
        val rows = MoveToHermesPresentation.checkingRows(
            MoveCheckingUi(signedIn = true, chats = 4, located = 2),
            "WebUI",
            "Hermes",
        )

        assertEquals(
            listOf(
                MoveStepRow(MoveStepState.Done, fmt("Signed in to %@", "Hermes"), null, number = null),
                MoveStepRow(MoveStepState.Done, fmt("Read %@’s chats", "WebUI"), plural("%lld chats", 4), number = null),
                MoveStepRow(MoveStepState.Waiting, fmt("Checking which are in %@", "Hermes"), fmt("Checked %lld of %lld", 2, 4), number = 3),
            ),
            rows,
        )
    }

    @Test
    fun `a failed source list stops the second step and leaves the third waiting`() {
        val rows = MoveToHermesPresentation.checkingRows(
            MoveCheckingUi(signedIn = true, chats = 4, sourceFailed = true),
            "WebUI",
            "Hermes",
        )

        assertEquals(
            listOf(
                MoveStepRow(MoveStepState.Done, fmt("Signed in to %@", "Hermes"), null, number = null),
                MoveStepRow(
                    MoveStepState.Failed,
                    fmt("Couldn’t read %@’s chats", "WebUI"),
                    fmt("%@ didn’t answer. Check that it’s running and that you’re signed in.", "WebUI"),
                    number = null,
                ),
                MoveStepRow(MoveStepState.Waiting, fmt("Checking which are in %@", "Hermes"), fmt("Checked %lld of %lld", 0, 4), number = null),
            ),
            rows,
        )
    }

    // MARK: A3 progress

    @Test
    fun `progress numbers the destination before a step reports`() {
        val rows = MoveToHermesPresentation.progressRows(null, "Hermes", destinationAdded = false)

        assertEquals(
            listOf(
                MoveStepRow(MoveStepState.Waiting, fmt("%@ added", "Hermes"), null, number = 1),
                MoveStepRow(MoveStepState.Waiting, plain("Applying titles, pins and folders"), null, number = null),
                MoveStepRow(MoveStepState.Waiting, plain("Finishing"), null, number = null),
            ),
            rows,
        )
    }

    @Test
    fun `a planned reconcile marks the destination done and itself current`() {
        val rows = MoveToHermesPresentation.progressRows(MoveStep.RECONCILING, "Hermes", destinationAdded = true)

        assertEquals(
            listOf(
                MoveStepRow(MoveStepState.Done, fmt("%@ added", "Hermes"), plain("Signed in"), number = null),
                MoveStepRow(MoveStepState.Waiting, plain("Applying titles, pins and folders"), null, number = 2),
                MoveStepRow(MoveStepState.Waiting, plain("Finishing"), null, number = null),
            ),
            rows,
        )
    }

    @Test
    fun `finishing marks the reconcile done and numbers the last step`() {
        val rows = MoveToHermesPresentation.progressRows(MoveStep.FINISHING, "Hermes", destinationAdded = true)

        assertEquals(
            listOf(
                MoveStepRow(MoveStepState.Done, fmt("%@ added", "Hermes"), plain("Signed in"), number = null),
                MoveStepRow(MoveStepState.Done, plain("Applying titles, pins and folders"), null, number = null),
                MoveStepRow(MoveStepState.Waiting, plain("Finishing"), null, number = 3),
            ),
            rows,
        )
    }

    // MARK: A4 report

    @Test
    fun `a chat the host reports Missing is reported as not copied`() {
        val missing = MoveToHermesSourceChat(id = "a", profile = "default", title = "Alpha")
        val present = MoveToHermesSourceChat(id = "b", profile = "default", title = "Beta")
        val review = MoveToHermesReview(
            firstMove = true,
            profiles = listOf(MoveToHermesProfileMapping("default", "default")),
            hermesProfiles = listOf("default"),
            entries = listOf(
                MoveToHermesScan.Entry(missing, MoveToHermesLocation.Missing),
                MoveToHermesScan.Entry(present, MoveToHermesLocation.Present("default")),
            ),
        )

        // Metadata only: the Missing chat is never written, so the report names it as staying.
        val report = MoveToHermesProgress(review, emptyList()).report()

        assertEquals(listOf("a"), report.notCopied)
        assertEquals(
            MoveStepRow(MoveStepState.Attention, plural("%lld not copied", 1)),
            MoveToHermesPresentation.reportRows(report, "Hermes").first(),
        )
    }

    @Test
    fun `a chat in a Profile kept on the webui is reported as kept there`() {
        val kept = MoveToHermesSourceChat(id = "a", profile = "work", title = "Alpha")
        val review = MoveToHermesReview(
            firstMove = true,
            profiles = emptyList(),
            keptOnWebui = listOf("work"),
            hermesProfiles = listOf("personal"),
            entries = listOf(MoveToHermesScan.Entry(kept, MoveToHermesLocation.Missing)),
        )

        val report = MoveToHermesProgress(review, emptyList()).report()

        assertEquals(listOf("a"), report.keptOnWebui)
        assertTrue(report.notCopied.isEmpty())
        assertEquals(
            MoveStepRow(MoveStepState.Attention, plural("%lld kept there", 1)),
            MoveToHermesPresentation.reportRows(report, "Hermes").first(),
        )
    }

    @Test
    fun `an empty report lists nothing`() {
        assertEquals(emptyList<MoveStepRow>(), MoveToHermesPresentation.reportRows(MoveToHermesReport(), "Hermes"))
    }

    @Test
    fun `report rows carry the applied and not-applied counts`() {
        val rows = MoveToHermesPresentation.reportRows(
            MoveToHermesReport(changesApplied = 2, changesRejected = listOf(RejectedChange(title("a"), "reserved"))),
            "Hermes",
        )

        assertEquals(
            listOf(
                MoveStepRow(MoveStepState.Done, plural("%lld titles, pins and archives applied", 2)),
                MoveStepRow(MoveStepState.Attention, plural("%lld titles, pins or folders not applied", 1)),
            ),
            rows,
        )
    }

    @Test
    fun `unchecked chats and unconfirmed changes are listed for a look`() {
        val rows = MoveToHermesPresentation.reportRows(
            MoveToHermesReport(
                notReconciled = listOf("a", "b"),
                changesUnconfirmed = listOf(title("c")),
                titles = mapOf("a" to "Alpha", "b" to "Beta", "c" to "Gamma"),
            ),
            "Hermes",
        )

        assertEquals(
            listOf(
                MoveStepRow(
                    MoveStepState.Attention,
                    plural("%lld chats weren’t checked for titles, pins, folders or drafts.", 2),
                ),
                MoveStepRow(
                    MoveStepState.Attention,
                    plural("%lld changes couldn’t be confirmed", 1),
                    fmt("%@. Check them in %@.", MoveCopy.ListJoin(listOf(fmt("Title on “%@”", "Gamma"))), "Hermes"),
                ),
            ),
            rows,
        )
    }

    @Test
    fun `two chats sharing one missing folder count as two chats`() {
        val rows = MoveToHermesPresentation.reportRows(
            MoveToHermesReport(
                foldersMissing = listOf(folder("a", "/work"), folder("b", "/work")),
                recovered = true,
            ),
            "Hermes",
        )

        assertEquals(
            listOf(
                MoveStepRow(
                    MoveStepState.Attention,
                    plural("%lld chats open without a folder", 2),
                    plain("This host doesn’t have a matching folder."),
                ),
                MoveStepRow(
                    MoveStepState.Attention,
                    fmt(
                        "The record of what was sent can’t be trusted, so nothing more will be sent from it. " +
                            "Scan again to see what %@ still lacks.",
                        "Hermes",
                    ),
                ),
            ),
            rows,
        )
    }

    @Test
    fun `one missing-folder chat is one chat, not one folder`() {
        val rows = MoveToHermesPresentation.reportRows(
            MoveToHermesReport(foldersMissing = listOf(folder("a", "/work"))),
            "Hermes",
        )

        assertEquals(
            listOf(
                MoveStepRow(
                    MoveStepState.Attention,
                    plural("%lld chats open without a folder", 1),
                    plain("This host doesn’t have a matching folder."),
                ),
            ),
            rows,
        )
    }

    // MARK: 3A paused

    @Test
    fun `a save failure is the only step a paused pass adds`() {
        val rows = MoveToHermesPresentation.pausedRows(MovePause.SaveFailed, null, "Hermes")

        assertEquals(
            listOf(
                MoveStepRow(
                    MoveStepState.Failed,
                    plain("This device couldn’t save the move’s progress, so nothing more was sent."),
                ),
            ),
            rows,
        )
    }

    @Test
    fun `paused rows show the counts still to send`() {
        val rows = MoveToHermesPresentation.pausedRows(
            MovePause.WorkLeft,
            MoveSnapshot(
                report = MoveToHermesReport(changesApplied = 1),
                total = 3,
                changesLeft = 2,
                unplanned = 0,
            ),
            "Hermes",
        )

        assertEquals(
            listOf(
                MoveStepRow(
                    MoveStepState.Attention,
                    plain("Titles, pins and folders"),
                    fmt("%lld applied. %lld still to send.", 1, 2),
                ),
            ),
            rows,
        )
    }

    @Test
    fun `a paused pass with nothing left to send is done`() {
        val rows = MoveToHermesPresentation.pausedRows(
            MovePause.WorkLeft,
            MoveSnapshot(
                report = MoveToHermesReport(changesApplied = 2),
                total = 2,
                changesLeft = 0,
                unplanned = 0,
            ),
            "Hermes",
        )

        assertEquals(
            listOf(MoveStepRow(MoveStepState.Done, plain("Titles, pins and folders"), fmt("%lld applied.", 2))),
            rows,
        )
    }

    @Test
    fun `a paused pass without a snapshot shows no counts`() {
        assertEquals(
            emptyList<MoveStepRow>(),
            MoveToHermesPresentation.pausedRows(MovePause.WorkLeft, null, "Hermes"),
        )
    }

    @Test
    fun `a paused line points at storage only when the journal could not be saved`() {
        assertEquals("Free up some storage, then Resume.", MoveToHermesPresentation.pausedLine(MovePause.SaveFailed))
        assertEquals(
            "Some work didn't finish. Resume tries it again. Changes it can't confirm are listed, not sent again.",
            MoveToHermesPresentation.pausedLine(MovePause.WorkLeft),
        )
        assertEquals(
            "Some work didn't finish. Resume tries it again. Changes it can't confirm are listed, not sent again.",
            MoveToHermesPresentation.pausedLine(MovePause.Streaming(2)),
        )
    }

    // MARK: 4C could not start, finish-early A2

    @Test
    fun `could not start names the running move and the unsaved journal`() {
        assertEquals(
            fmt("A move from %@ is already in progress. Resume or finish it first.", "WebUI"),
            MoveToHermesPresentation.couldNotStartReason(MoveStartFailure.ALREADY_STARTED, "WebUI"),
        )
        assertEquals(
            plain("This device couldn’t save the move."),
            MoveToHermesPresentation.couldNotStartReason(MoveStartFailure.JOURNAL, "WebUI"),
        )
    }

    @Test
    fun `the finish message counts what stays behind`() {
        assertEquals(
            listOf(plain("The move stops retrying.")),
            MoveToHermesPresentation.finishMessage(null, "Hermes"),
        )
        assertEquals(
            listOf(
                plain("The move stops retrying."),
                plural("%lld titles, pins or folders won’t be applied.", 2),
                plural("%lld chats weren’t checked for titles, pins, folders or drafts.", 1),
                fmt(
                    "%lld chats were sent without a reply, so they may or may not be in %@. " +
                        "They’re listed for you to check.",
                    1,
                    "Hermes",
                ),
                fmt(
                    "Nothing in %@ is undone. Copy Missing Chats Again can later copy chats %@ still lacks, " +
                        "with their titles, pins and drafts. It can’t finish the titles, pins, folders or " +
                        "drafts left undone for chats already in %@.",
                    "Hermes",
                    "Hermes",
                    "Hermes",
                ),
            ),
            MoveToHermesPresentation.finishMessage(
                MoveToHermesReport(
                    changesNotApplied = listOf(title("a")),
                    changesRejected = listOf(RejectedChange(title("b"), "reserved")),
                    notReconciled = listOf("c"),
                    changesUnconfirmed = listOf(title("d")),
                ),
                "Hermes",
            ),
        )
    }

    // MARK: Lists and names

    @Test
    fun `short lists join up to three as a locale list and count the rest`() {
        // iOS `shortList`: up to three go through `ListFormatter.localizedString(byJoining:)`, so the
        // screen joins them with the active locale's list words (not English "and"); more than
        // three read "%@ and %lld more" (HermesMobile/Features/MoveToHermes/MoveToHermesView.swift:694).
        assertEquals(plain(""), MoveToHermesPresentation.shortList(emptyList()))
        assertEquals(
            MoveCopy.ListJoin(listOf(plain("A"))),
            MoveToHermesPresentation.shortList(listOf(plain("A"))),
        )
        assertEquals(
            MoveCopy.ListJoin(listOf(plain("A"), plain("B"))),
            MoveToHermesPresentation.shortList(listOf(plain("A"), plain("B"))),
        )
        assertEquals(
            MoveCopy.ListJoin(listOf(plain("A"), plain("B"), plain("C"))),
            MoveToHermesPresentation.shortList(listOf(plain("A"), plain("B"), plain("C"))),
        )
        assertEquals(
            MoveCopy.Key(
                "%@ and %lld more",
                listOf(MoveCopy.Joined(listOf(plain("A"), plain("B"), plain("C")))),
                2,
            ),
            MoveToHermesPresentation.shortList(listOf(plain("A"), plain("B"), plain("C"), plain("D"), plain("E"))),
        )
    }

    @Test
    fun `change lists name the affected titles`() {
        val report = MoveToHermesReport(titles = mapOf("a" to "Alpha", "b" to "Beta"))

        assertEquals(
            MoveCopy.ListJoin(listOf(fmt("Title on “%@”", "Alpha"), fmt("Pin on “%@”", "Beta"))),
            MoveToHermesPresentation.changeList(
                report,
                listOf(title("a"), Operation("b", "default", Change.Pinned(from = false, to = true))),
            ),
        )
        assertEquals(
            MoveCopy.Key(
                "%@ and %lld more",
                listOf(
                    MoveCopy.Joined(
                        listOf(
                            fmt("Folder on “%@”", "Alpha"),
                            fmt("Title on “%@”", "Beta"),
                            fmt("Title on “%@”", "c"),
                        ),
                    ),
                ),
                1,
            ),
            MoveToHermesPresentation.changeList(
                report,
                listOf(
                    folder("a", "/work"),
                    title("b"),
                    title("c"),
                    title("d"),
                ),
            ),
        )
    }

    @Test
    fun `a server name falls back to its host`() {
        assertEquals("Hermes", MoveToHermesPresentation.name(destination))
        assertEquals(
            "hermes.example",
            MoveToHermesPresentation.name(testServer("https://hermes.example", "", ServerKind.Dashboard)),
        )
        assertEquals(
            "hermes.example",
            MoveToHermesPresentation.name(testServer("https://hermes.example", "   ", ServerKind.Dashboard)),
        )
    }

    private fun plain(template: String) = MoveCopy.plain(template)

    private fun fmt(template: String, vararg arguments: Any?) = MoveCopy.format(template, *arguments)

    private fun plural(template: String, quantity: Int, vararg arguments: Any?) =
        MoveCopy.plural(template, quantity, *arguments)

    private fun title(id: String) = Operation(id, "default", Change.Title(from = null, to = "Title"))

    private fun folder(id: String, path: String) = Operation(id, "default", Change.Folder(from = null, to = path))
}
