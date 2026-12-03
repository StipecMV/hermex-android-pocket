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
                MoveStepRow(MoveStepState.Waiting, "Signed in to Hermes", null, number = 1),
                MoveStepRow(MoveStepState.Waiting, "Read WebUI's chats", null, number = null),
                MoveStepRow(MoveStepState.Waiting, "Checking which are in Hermes", null, number = null),
            ),
            rows,
        )
    }

    @Test
    fun `a signed-in host moves the check on to reading the source`() {
        val rows = MoveToHermesPresentation.checkingRows(MoveCheckingUi(signedIn = true), "WebUI", "Hermes")

        assertEquals(
            listOf(
                MoveStepRow(MoveStepState.Done, "Signed in to Hermes", null, number = null),
                MoveStepRow(MoveStepState.Waiting, "Read WebUI's chats", null, number = 2),
                MoveStepRow(MoveStepState.Waiting, "Checking which are in Hermes", null, number = null),
            ),
            rows,
        )
    }

    @Test
    fun `a host error stops the check on its first step`() {
        val rows = MoveToHermesPresentation.checkingRows(
            MoveCheckingUi(hostError = "Check the address."),
            "WebUI",
            "Hermes",
        )

        assertEquals(
            listOf(
                MoveStepRow(MoveStepState.Failed, "Signed in to Hermes", "Check the address.", number = null),
                MoveStepRow(MoveStepState.Waiting, "Read WebUI's chats", null, number = null),
                MoveStepRow(MoveStepState.Waiting, "Checking which are in Hermes", null, number = null),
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
                MoveStepRow(MoveStepState.Done, "Signed in to Hermes", null, number = null),
                MoveStepRow(MoveStepState.Done, "Read WebUI's chats", "4 chats", number = null),
                MoveStepRow(MoveStepState.Waiting, "Checking which are in Hermes", "Checked 2 of 4", number = 3),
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
                MoveStepRow(MoveStepState.Done, "Signed in to Hermes", null, number = null),
                MoveStepRow(
                    MoveStepState.Failed,
                    "Couldn't read WebUI's chats",
                    "WebUI didn't answer. Check that it's running and that you're signed in.",
                    number = null,
                ),
                MoveStepRow(MoveStepState.Waiting, "Checking which are in Hermes", "Checked 0 of 4", number = null),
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
                MoveStepRow(MoveStepState.Waiting, "Hermes added", null, number = 1),
                MoveStepRow(MoveStepState.Waiting, "Applying titles, pins and folders", null, number = null),
                MoveStepRow(MoveStepState.Waiting, "Finishing", null, number = null),
            ),
            rows,
        )
    }

    @Test
    fun `a planned reconcile marks the destination done and itself current`() {
        val rows = MoveToHermesPresentation.progressRows(MoveStep.RECONCILING, "Hermes", destinationAdded = true)

        assertEquals(
            listOf(
                MoveStepRow(MoveStepState.Done, "Hermes added", "Signed in", number = null),
                MoveStepRow(MoveStepState.Waiting, "Applying titles, pins and folders", null, number = 2),
                MoveStepRow(MoveStepState.Waiting, "Finishing", null, number = null),
            ),
            rows,
        )
    }

    @Test
    fun `finishing marks the reconcile done and numbers the last step`() {
        val rows = MoveToHermesPresentation.progressRows(MoveStep.FINISHING, "Hermes", destinationAdded = true)

        assertEquals(
            listOf(
                MoveStepRow(MoveStepState.Done, "Hermes added", "Signed in", number = null),
                MoveStepRow(MoveStepState.Done, "Applying titles, pins and folders", null, number = null),
                MoveStepRow(MoveStepState.Waiting, "Finishing", null, number = 3),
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
            MoveStepRow(MoveStepState.Attention, "%lld not copied", quantity = 1),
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
                MoveStepRow(MoveStepState.Done, "2 titles, pins and archives applied"),
                MoveStepRow(MoveStepState.Attention, "1 titles, pins or folders not applied"),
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
                    "2 chats weren't checked for titles, pins, folders or drafts.",
                ),
                MoveStepRow(
                    MoveStepState.Attention,
                    "1 changes couldn't be confirmed",
                    "Title on “Gamma”. Check them in Hermes.",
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
                    "%lld chats open without a folder",
                    "This host doesn’t have a matching folder.",
                    quantity = 2,
                ),
                MoveStepRow(
                    MoveStepState.Attention,
                    "This move started over, so earlier results are unknown.",
                    "Scan again to see what Hermes still lacks.",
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
                    "%lld chats open without a folder",
                    "This host doesn’t have a matching folder.",
                    quantity = 1,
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
                    "This device couldn't save the move's progress, so nothing more was sent.",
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
                    "Titles, pins and folders",
                    "1 applied. 2 still to send.",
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
            listOf(MoveStepRow(MoveStepState.Done, "Titles, pins and folders", "2 applied.")),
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
            "A move from WebUI is already in progress. Resume or finish it first.",
            MoveToHermesPresentation.couldNotStartReason(MoveStartFailure.ALREADY_STARTED, "WebUI"),
        )
        assertEquals(
            "This device couldn't save the move.",
            MoveToHermesPresentation.couldNotStartReason(MoveStartFailure.JOURNAL, "WebUI"),
        )
    }

    @Test
    fun `the finish message counts what stays behind`() {
        assertEquals(
            "The move stops retrying.",
            MoveToHermesPresentation.finishMessage(null, "Hermes"),
        )
        assertEquals(
            "The move stops retrying. 2 titles, pins or folders won't be applied. " +
                "1 chats weren't checked for titles, pins, folders or drafts. " +
                "1 changes were sent without a reply, so they may or may not be in Hermes. " +
                "They're listed for you to check. Nothing in Hermes is undone.",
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
    fun `short lists join up to three and count the rest`() {
        assertEquals("", MoveToHermesPresentation.shortList(emptyList()))
        assertEquals("A", MoveToHermesPresentation.shortList(listOf("A")))
        assertEquals("A and B", MoveToHermesPresentation.shortList(listOf("A", "B")))
        assertEquals("A, B and C", MoveToHermesPresentation.shortList(listOf("A", "B", "C")))
        assertEquals("A, B and C and 2 more", MoveToHermesPresentation.shortList(listOf("A", "B", "C", "D", "E")))
    }

    @Test
    fun `change lists name the affected titles`() {
        val report = MoveToHermesReport(titles = mapOf("a" to "Alpha", "b" to "Beta"))

        assertEquals(
            "Title on “Alpha” and Pin on “Beta”",
            MoveToHermesPresentation.changeList(
                report,
                listOf(title("a"), Operation("b", "default", Change.Pinned(from = false, to = true))),
            ),
        )
        assertEquals(
            "Folder on “Alpha”, Title on “Beta” and Title on “c” and 1 more",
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

    private fun title(id: String) = Operation(id, "default", Change.Title(from = null, to = "Title"))

    private fun folder(id: String, path: String) = Operation(id, "default", Change.Folder(from = null, to = path))
}
