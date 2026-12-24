package com.uzairansar.hermex.data.screen

import com.uzairansar.hermex.data.secure.SecretStore
import com.uzairansar.hermex.transport.HermesCalls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * The viewing session's state machine, ported from iOS `ScreenSession.swift`: attach, hold the
 * lease, detach, and the stream outcomes that decide what comes next. A scripted host stands in
 * for the gateway and the plugin routes, so no socket or server is involved.
 */
class ScreenSessionTest {
    @Test
    fun openingAttachesToTheBotDesktopAndGoesLiveAtTheFirstFrame() = runTest {
        val calls = FakeCalls()
        val session = newSession(calls)

        session.open()
        runCurrent()

        assertEquals(1, calls.observations.size)
        assertEquals(listOf(ScreenSource.BotDesktop), calls.observations)
        assertEquals(listOf("wss://host/stream?ticket=ticket-1"), calls.urls)

        calls.sockets.single().feed(rfbHandshake(width = 2, height = 1))
        calls.sockets.single().feed(rfbRawUpdate(width = 2, height = 1, pixels = intArrayOf(RED, GREEN)))
        runCurrent()

        assertEquals(ScreenSession.Phase.Live, session.phase.value)
        assertEquals(ScreenSource.BotDesktop, session.source.value)
        assertEquals(ScreenSession.Control.Bot, session.control.value)
        assertEquals(2, session.frames.latest?.width)
        assertNotNull(session.frames.latest)
    }

    @Test
    fun aSavedHoldMovesToTheNewViewerIdWithoutAPrompt() = runTest {
        val holds = ScreenHoldStore(MemorySecrets())
        holds.save(ScreenHold(listOf("old-viewer"), true, 0L, ScreenSource.BotDesktop), SERVER, PROFILE)
        val calls = FakeCalls()
        calls.botStatus = screenStatus(lease = ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash("old-viewer")))
        val session = newSession(calls, holds)

        session.open()
        runCurrent()

        assertEquals(listOf("viewer-1"), calls.acquires)
        assertEquals(listOf("viewer-1"), holds.hold(SERVER, PROFILE)?.viewerIds)
        assertEquals(ScreenSession.Control.Mine, session.control.value)
    }

    @Test
    fun leavingReleasesOnlyTheHoldItTook() = runTest {
        val holds = ScreenHoldStore(MemorySecrets())
        holds.save(ScreenHold(listOf("viewer-old"), true, 0L, ScreenSource.BotDesktop), SERVER, PROFILE)
        val calls = FakeCalls()
        calls.botStatus = screenStatus(lease = ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash("viewer-old")))
        val session = newSession(calls, holds)
        session.open()
        runCurrent()
        assertEquals(ScreenSession.Control.Mine, session.control.value)

        session.leave()
        runCurrent()

        assertEquals(listOf(listOf("viewer-1")), calls.releases)
        assertNull(holds.hold(SERVER, PROFILE))
        assertEquals(ScreenSession.Control.Bot, session.control.value)
        assertTrue("the session's socket is closed", calls.closeCount >= 1)
    }

    @Test
    fun aTakeoverBySomeoneElseShowsAsTheirs() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(lease = ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash("someone-else")))
        val session = newSession(calls)

        session.open()
        runCurrent()

        assertEquals(ScreenSession.Control.Other, session.control.value)
    }

    @Test
    fun controlTakenEndsTheHoldAndReattachesAsAWatcher() = runTest {
        val holds = ScreenHoldStore(MemorySecrets())
        holds.save(ScreenHold(listOf("viewer-old"), true, 0L, ScreenSource.BotDesktop), SERVER, PROFILE)
        val calls = FakeCalls()
        calls.botStatus = screenStatus(lease = ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash("viewer-old")))
        val session = newSession(calls, holds)
        session.open()
        runCurrent()
        val first = calls.sockets.single()
        first.feed(rfbHandshake(width = 1, height = 1))
        first.feed(rfbRawUpdate(width = 1, height = 1, pixels = intArrayOf(RED)))
        runCurrent()

        first.end(4000)
        runCurrent()

        assertNull("the hold is gone with the takeover", holds.hold(SERVER, PROFILE))
        assertEquals(ScreenSession.Notice.SomeoneTookOver, session.notice.value)
        assertEquals(ScreenSession.Control.Other, session.control.value)
        assertEquals("a new ticket is spent", 2, calls.observations.size)
        assertEquals(2, calls.sockets.size)
    }

    @Test
    fun theHostsOwnHandBackForgetsTheHold() = runTest {
        val holds = ScreenHoldStore(MemorySecrets())
        holds.save(ScreenHold(listOf("viewer-old"), true, 0L, ScreenSource.BotDesktop), SERVER, PROFILE)
        val calls = FakeCalls()
        calls.botStatus = screenStatus(lease = ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash("viewer-old")))
        val session = newSession(calls, holds)
        session.open()
        runCurrent()
        val socket = calls.sockets.single()
        socket.feed(rfbHandshake(width = 1, height = 1))
        socket.feed(rfbRawUpdate(width = 1, height = 1, pixels = intArrayOf(RED)))
        runCurrent()

        // The host's timer handed the screen back: it ends the stream and, with it, its lease.
        socket.end(4002)
        runCurrent()

        assertNull(holds.hold(SERVER, PROFILE))
        assertEquals(ScreenSession.Notice.HandedBackAutomatically, session.notice.value)
        assertEquals(ScreenSession.Control.Bot, session.control.value)
    }

    @Test
    fun anExpiredTicketReopensOnceWithANewOne() = runTest {
        val calls = FakeCalls()
        val session = newSession(calls)
        session.open()
        runCurrent()

        calls.sockets.single().end(4401)
        runCurrent()

        assertEquals(2, calls.observations.size)
        assertEquals(2, calls.sockets.size)
    }

    @Test
    fun aStoppedScreenSettlesWithoutATicket() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(running = false)
        val session = newSession(calls)

        session.open()
        runCurrent()

        assertEquals(ScreenSession.Phase.Stopped, session.phase.value)
        assertEquals(emptyList<ScreenSource>(), calls.observations)
        assertEquals(ScreenSession.Control.Bot, session.control.value)
    }

    // #556: the Bot Desktop is installed but not started. Opening the Screen (or Check Again)
    // has to ask the host to start it (`display.start`), as iOS's Start Screen does, and then
    // observe the running screen. Without the start it only re-reads "off" and never streams.
    @Test
    fun openingAnOffScreenStartsTheBotDesktopAndThenObserves() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(running = false)
        calls.onStart = { calls.botStatus = calls.botStatus.copy(running = true) }
        val session = newSession(calls)

        session.open()
        runCurrent()

        assertEquals("an off screen is started before anything else", listOf(ScreenSource.BotDesktop), calls.starts)
        assertEquals(listOf("start", "observe"), calls.callOrder)
        assertEquals(listOf(ScreenSource.BotDesktop), calls.observations)
        assertEquals(1, calls.sockets.size)

        calls.sockets.single().feed(rfbHandshake(width = 1, height = 1))
        calls.sockets.single().feed(rfbRawUpdate(width = 1, height = 1, pixels = intArrayOf(RED)))
        runCurrent()

        assertEquals("the stream then connects to the started desktop", ScreenSession.Phase.Live, session.phase.value)
    }

    @Test
    fun aRefusedStartShowsTheHostsWords() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(running = false)
        calls.startFailure = ScreenRefusal(
            ScreenCallFailure(HermesCalls.ERROR_DISPLAY, refusal = null, message = "Not enough memory on the host"),
        )
        val session = newSession(calls)

        session.open()
        runCurrent()

        assertEquals(listOf(ScreenSource.BotDesktop), calls.starts)
        assertEquals(ScreenSession.Phase.Blocked("Not enough memory on the host"), session.phase.value)
        assertEquals("nothing is observed when the start was refused", emptyList<ScreenSource>(), calls.observations)
    }

    @Test
    fun aBlockedHostIsNeverAskedToStart() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(running = false, blocker = "Not enough memory")
        val session = newSession(calls)

        session.open()
        runCurrent()

        assertEquals("the host already said why it can't start", emptyList<ScreenSource>(), calls.starts)
        assertEquals(ScreenSession.Phase.Blocked("Not enough memory"), session.phase.value)
    }

    @Test
    fun aHostMissingPackagesIsNeverAskedToStart() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(running = false, installed = false, installCommand = "apt install xfce4")
        val session = newSession(calls)

        session.open()
        runCurrent()

        assertEquals("installing the desktop is the user's call, not a start", emptyList<ScreenSource>(), calls.starts)
        assertEquals(ScreenSession.Phase.NeedsPackages("apt install xfce4"), session.phase.value)
    }

    @Test
    fun aStartThatLeavesTheScreenOffSettlesStoppedAndCheckAgainAsksAgain() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(running = false)
        val session = newSession(calls)

        session.open()
        runCurrent()

        assertEquals(listOf(ScreenSource.BotDesktop), calls.starts)
        assertEquals("the host said it is still off, so the open settles", ScreenSession.Phase.Stopped, session.phase.value)
        assertEquals(emptyList<ScreenSource>(), calls.observations)

        // Check Again.
        session.open()
        runCurrent()

        assertEquals("a fresh open asks the host to start it again", 2, calls.starts.size)
    }

    @Test
    fun theExplicitStartAsksTheHostAndThenOpens() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(running = false)
        calls.onStart = { calls.botStatus = calls.botStatus.copy(running = true) }
        val session = newSession(calls)

        session.start()
        runCurrent()

        assertEquals(listOf(ScreenSource.BotDesktop), calls.starts)
        assertEquals(listOf("start", "observe"), calls.callOrder)
        assertEquals(1, calls.sockets.size)
    }

    @Test
    fun aRefusedExplicitStartSettlesOnTheHostsWords() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(running = false)
        calls.startFailure = ScreenRefusal(
            ScreenCallFailure(HermesCalls.ERROR_DISPLAY, refusal = null, message = "Not enough memory on the host"),
        )
        val session = newSession(calls)

        session.start()
        runCurrent()

        assertEquals(ScreenSession.Phase.Blocked("Not enough memory on the host"), session.phase.value)
        assertEquals(emptyList<ScreenSource>(), calls.observations)
    }

    @Test
    fun aStopLeavesTheScreenOffInsteadOfStartingItAgain() = runTest {
        val calls = FakeCalls()
        val session = newSession(calls)
        session.open()
        runCurrent()
        calls.sockets.single().feed(rfbHandshake(width = 1, height = 1))
        calls.sockets.single().feed(rfbRawUpdate(width = 1, height = 1, pixels = intArrayOf(RED)))
        runCurrent()
        assertEquals(ScreenSession.Phase.Live, session.phase.value)

        calls.botStatus = screenStatus(running = false)
        session.stopScreen(force = false)
        runCurrent()

        assertEquals(listOf(ScreenSource.BotDesktop to false), calls.stops)
        assertEquals("the read after a Stop must not start it again", emptyList<ScreenSource>(), calls.starts)
        assertEquals(ScreenSession.Phase.Stopped, session.phase.value)
    }

    @Test
    fun aBlockerIsShownInTheHostsWordsBeforeMissingPackages() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(running = false, installed = false, blocker = "Not enough memory")
        val session = newSession(calls)

        session.open()
        runCurrent()

        assertEquals(ScreenSession.Phase.Blocked("Not enough memory"), session.phase.value)
    }

    @Test
    fun aMissingDesktopSettlesOnItsInstallCommand() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(running = false, installed = false, installCommand = "apt install xfce4")
        val session = newSession(calls)

        session.open()
        runCurrent()

        assertEquals(ScreenSession.Phase.NeedsPackages("apt install xfce4"), session.phase.value)
    }

    @Test
    fun aHostWithoutDisplayMethodsIsUnavailable() = runTest {
        val calls = FakeCalls()
        calls.statusFailure = ScreenRefusal(ScreenCallFailure(-32601, null, "Method not found"))
        val session = newSession(calls)

        session.open()
        runCurrent()

        assertEquals(ScreenSession.Phase.Unavailable, session.phase.value)
    }

    @Test
    fun takingOverAcquiresTheViewerIdAndSavesAConfirmedHold() = runTest {
        val holds = ScreenHoldStore(MemorySecrets())
        val calls = FakeCalls()
        val session = newSession(calls, holds)
        session.open()
        runCurrent()

        session.takeOver()
        runCurrent()

        assertEquals(listOf("viewer-1"), calls.acquires)
        assertEquals(ScreenSession.Control.Mine, session.control.value)
        val hold = holds.hold(SERVER, PROFILE)
        assertEquals(listOf("viewer-1"), hold?.viewerIds)
        assertTrue("the host answered for it", hold?.isConfirmed == true)
        assertNull(session.notice.value)
    }

    @Test
    fun aRefusedTakeOverForgetsTheHoldAndSaysSo() = runTest {
        val holds = ScreenHoldStore(MemorySecrets())
        val calls = FakeCalls()
        calls.acquireFailure = ScreenRefusal(
            ScreenCallFailure(HermesCalls.ERROR_DISPLAY, refusal = "someone_holds", message = null),
        )
        val session = newSession(calls, holds)
        session.open()
        runCurrent()

        session.takeOver()
        runCurrent()

        assertNull("nothing was taken", holds.hold(SERVER, PROFILE))
        assertEquals(ScreenSession.Control.Bot, session.control.value)
        assertEquals(ScreenSession.Notice.TakeOverFailed, session.notice.value)
    }

    @Test
    fun aTakeOverWhoseReplyWasLostReadsTheHostAgain() = runTest {
        val calls = FakeCalls()
        calls.acquireFailure = IOException("the reply never came")
        val session = newSession(calls)
        session.open()
        runCurrent()

        session.takeOver()
        runCurrent()

        assertEquals("the lost reply may have landed, so the host is read again", 2, calls.observations.size)
        assertEquals(listOf("viewer-1"), calls.acquires)
    }

    @Test
    fun handingBackReleasesTheHoldAndReturnsControl() = runTest {
        val holds = ScreenHoldStore(MemorySecrets())
        holds.save(ScreenHold(listOf("viewer-old"), true, 0L, ScreenSource.BotDesktop), SERVER, PROFILE)
        val calls = FakeCalls()
        calls.botStatus = screenStatus(lease = ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash("viewer-old")))
        val session = newSession(calls, holds)
        session.open()
        runCurrent()
        assertEquals(ScreenSession.Control.Mine, session.control.value)

        session.handBack()
        runCurrent()

        assertEquals("the hold moves to the new viewer id, and that is what is released", listOf(listOf("viewer-1")), calls.releases)
        assertNull(holds.hold(SERVER, PROFILE))
        assertEquals(ScreenSession.Control.Bot, session.control.value)
    }

    @Test
    fun aFailedHandBackKeepsTheHoldAndSaysTheBotStaysPaused() = runTest {
        val holds = ScreenHoldStore(MemorySecrets())
        holds.save(ScreenHold(listOf("viewer-1"), true, 0L, ScreenSource.BotDesktop), SERVER, PROFILE)
        val calls = FakeCalls()
        calls.botStatus = screenStatus(lease = ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash("viewer-1")))
        calls.releaseFailure = IOException("the host never answered")
        val session = newSession(calls, holds)
        session.open()
        runCurrent()
        assertEquals(ScreenSession.Control.Mine, session.control.value)

        session.handBack()
        runCurrent()

        assertEquals("a hand-back counts only when the lease says it went", ScreenSession.Control.Mine, session.control.value)
        assertNotNull("the hold is kept for the retry", holds.hold(SERVER, PROFILE))
        assertEquals(ScreenSession.Notice.HandBackFailed, session.notice.value)
    }

    @Test
    fun forceHandBackClearsWhoeverHoldsItWithoutAHoldOfItsOwn() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(lease = ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash("someone-else")))
        val session = newSession(calls)
        session.open()
        runCurrent()
        assertEquals(ScreenSession.Control.Other, session.control.value)

        session.forceHandBack()
        runCurrent()

        assertEquals(listOf(ScreenSource.BotDesktop), calls.releaseAnyCalls)
        assertEquals(ScreenSession.Control.Bot, session.control.value)
        assertNull(session.notice.value)
    }

    @Test
    fun aFailedForceHandBackSaysSo() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(lease = ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash("someone-else")))
        calls.releaseAnyFailure = IOException("the host never answered")
        val session = newSession(calls)
        session.open()
        runCurrent()

        session.forceHandBack()
        runCurrent()

        assertEquals(ScreenSession.Notice.ForceFailed, session.notice.value)
        assertEquals("nothing says it moved", ScreenSession.Control.Other, session.control.value)
    }

    @Test
    fun anIdleHoldHandsBackAtTheLimit() = runTest {
        val holds = ScreenHoldStore(MemorySecrets())
        holds.save(ScreenHold(listOf("viewer-1"), true, 0L, ScreenSource.BotDesktop), SERVER, PROFILE)
        val calls = FakeCalls()
        calls.botStatus = screenStatus(lease = ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash("viewer-1")))
        val session = newSession(calls, holds, idleLimit = 15.minutes)

        session.open()
        runCurrent()
        assertEquals(ScreenSession.Control.Mine, session.control.value)

        testScheduler.advanceTimeBy(15.minutes.inWholeMilliseconds)
        runCurrent()

        assertEquals(listOf(listOf("viewer-1")), calls.releases)
        assertNull(holds.hold(SERVER, PROFILE))
        assertEquals(ScreenSession.Control.Bot, session.control.value)
        assertEquals(ScreenSession.Notice.HandedBackAutomatically, session.notice.value)
    }

    @Test
    fun aHostWithoutStockScreenStreamsThroughThePlugin() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(supported = false, running = false)
        calls.hostStatus = hostScreenStatus()
        calls.pluginState = ScreenPlugin.State.Live
        val session = newSession(calls)

        session.open()
        runCurrent()

        assertEquals(ScreenSource.HostDesktop, session.source.value)
        assertEquals(listOf(ScreenSource.HostDesktop), calls.observations)
        calls.sockets.single().feed(rfbHandshake(width = 1, height = 1))
        calls.sockets.single().feed(rfbRawUpdate(width = 1, height = 1, pixels = intArrayOf(RED)))
        runCurrent()
        assertEquals(ScreenSession.Phase.Live, session.phase.value)
    }

    @Test
    fun aHostWithoutThePluginOffersItsInstall() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(supported = false, running = false)
        calls.pluginState = ScreenPlugin.State.NotInstalled
        val session = newSession(calls)

        session.open()
        runCurrent()

        assertEquals(ScreenSession.Phase.PluginNotInstalled, session.phase.value)
        assertEquals(emptyList<ScreenSource>(), calls.observations)
    }

    @Test
    fun aLeaseEventNamesThisViewerAsTheHolder() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(lease = ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash("someone-else")))
        val session = newSession(calls)
        session.open()
        runCurrent()
        assertEquals(ScreenSession.Control.Other, session.control.value)

        session.handleEvent(
            buildJsonObject {
                put("type", "display.lease")
                put(
                    "payload",
                    buildJsonObject {
                        put("profile_key", "work-key")
                        put(
                            "lease",
                            buildJsonObject {
                                put("holder", "human")
                                put("viewer_hash", ScreenLease.hash("viewer-1"))
                            },
                        )
                    },
                )
            },
        )

        assertEquals(ScreenSession.Control.Mine, session.control.value)
    }

    @Test
    fun stoppingSettlesTheHostOnItsStoppedState() = runTest {
        val calls = FakeCalls()
        val session = newSession(calls)
        session.open()
        runCurrent()
        calls.sockets.single().feed(rfbHandshake(width = 1, height = 1))
        calls.sockets.single().feed(rfbRawUpdate(width = 1, height = 1, pixels = intArrayOf(RED)))
        runCurrent()
        assertEquals(ScreenSession.Phase.Live, session.phase.value)

        calls.botStatus = screenStatus(running = false)
        session.stopScreen(force = false)
        runCurrent()

        assertEquals(listOf(ScreenSource.BotDesktop to false), calls.stops)
        assertEquals("the status read after the stop settles it", ScreenSession.Phase.Stopped, session.phase.value)
        assertNull(session.notice.value)
    }

    @Test
    fun aRefusedStopSaysSoAndARetryClearsIt() = runTest {
        val calls = FakeCalls()
        val session = newSession(calls)
        session.open()
        runCurrent()
        calls.stopFailure = ScreenRefusal(
            ScreenCallFailure(HermesCalls.ERROR_DISPLAY, refusal = null, message = null),
        )

        session.stopScreen(force = false)
        runCurrent()

        assertEquals(ScreenSession.Notice.StopFailed, session.notice.value)

        calls.stopFailure = null
        calls.botStatus = screenStatus(running = false)
        session.stopScreen(force = false)
        runCurrent()

        assertNull("a stop that works clears the notice", session.notice.value)
        assertEquals(ScreenSession.Phase.Stopped, session.phase.value)
    }

    @Test
    fun stoppingSomeoneElsesScreenForcesThroughTheirTakeover() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(
            lease = ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash("someone-else")),
        )
        val session = newSession(calls)
        session.open()
        runCurrent()
        assertEquals(ScreenSession.Control.Other, session.control.value)

        session.stopScreen(force = true)
        runCurrent()

        assertEquals(listOf(ScreenSource.BotDesktop to true), calls.stops)
    }

    @Test
    fun removingThePluginReleasesAnyHoldFirst() = runTest {
        val holds = ScreenHoldStore(MemorySecrets())
        val calls = FakeCalls()
        calls.botStatus = screenStatus(supported = false, running = false)
        calls.hostStatus = hostScreenStatus()
        calls.pluginState = ScreenPlugin.State.Live
        val session = newSession(calls, holds)
        session.open()
        runCurrent()
        calls.sockets.single().feed(rfbHandshake(width = 1, height = 1))
        calls.sockets.single().feed(rfbRawUpdate(width = 1, height = 1, pixels = intArrayOf(RED)))
        runCurrent()
        session.takeOver()
        runCurrent()
        assertEquals(ScreenSession.Control.Mine, session.control.value)

        // After removal the host's plugin routes are gone, as iOS's read finds them.
        calls.pluginState = ScreenPlugin.State.NotInstalled
        session.removePlugin()
        runCurrent()

        assertEquals("Hermes runs no plugin code, so the hold goes first", listOf("release", "remove"), calls.order)
        assertEquals(1, calls.removals)
        assertNull(holds.hold(SERVER, PROFILE))
        assertEquals(ScreenSession.Phase.PluginNotInstalled, session.phase.value)
    }

    @Test
    fun aTakeoverDuringTheConfirmationStopsTheRemoval() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(supported = false, running = false)
        calls.hostStatus = hostScreenStatus()
        calls.pluginState = ScreenPlugin.State.Live
        val session = newSession(calls)
        session.open()
        runCurrent()
        calls.sockets.single().feed(rfbHandshake(width = 1, height = 1))
        calls.sockets.single().feed(rfbRawUpdate(width = 1, height = 1, pixels = intArrayOf(RED)))
        runCurrent()

        // Someone took over while the confirmation was open: removing would strand their hold.
        calls.hostStatus = hostScreenStatus().copy(
            lease = ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash("someone-else")),
        )
        session.removePlugin()
        runCurrent()

        assertEquals(0, calls.removals)
        assertEquals(ScreenSession.Notice.PluginActionFailed, session.notice.value)
    }

    @Test
    fun thePluginCanBeRemovedOnlyWithNoTakeoverOnIt() = runTest {
        val calls = FakeCalls()
        calls.botStatus = screenStatus(supported = false, running = false)
        calls.hostStatus = hostScreenStatus()
        calls.pluginState = ScreenPlugin.State.Live
        val session = newSession(calls)
        session.open()
        runCurrent()
        calls.sockets.single().feed(rfbHandshake(width = 1, height = 1))
        calls.sockets.single().feed(rfbRawUpdate(width = 1, height = 1, pixels = intArrayOf(RED)))
        runCurrent()
        assertTrue("nobody holds it, so it can be removed", session.canRemovePlugin)

        calls.hostStatus = hostScreenStatus().copy(
            lease = ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash("someone-else")),
        )
        calls.sockets.single().end(4000)
        runCurrent()

        assertEquals(ScreenSession.Control.Other, session.control.value)
        assertFalse("a takeover on it would be stranded by a removal", session.canRemovePlugin)
    }

    @Test
    fun aBotDesktopOffersNoPluginRemoval() = runTest {
        val session = newSession(FakeCalls())
        session.open()
        runCurrent()

        assertFalse(session.canRemovePlugin)
    }

    /**
     * iOS `testInputOnlyGoesOutWhileHoldingAndModifiersWrapTheNextKey` (#306): a watcher sends no
     * input, a latched modifier wraps the next key, and typing sends the letter's keysym.
     */
    @Test
    fun inputOnlyGoesOutWhileHoldingAndModifiersWrapTheNextKey() = runTest {
        val calls = FakeCalls()
        val session = newSession(calls)
        session.open()
        runCurrent()
        val socket = calls.sockets.single()
        socket.feed(rfbHandshake(width = 2, height = 1))
        socket.feed(rfbRawUpdate(width = 2, height = 1, pixels = intArrayOf(RED, GREEN)))
        runCurrent()
        assertEquals(ScreenSession.Control.Bot, session.control.value)

        fun inputFrames(): List<Byte> = socket.sent
            .filter { it.isNotEmpty() && (it[0] == 4.toByte() || it[0] == 5.toByte()) }
            .flatMap { it.toList() }

        session.press(ScreenKey.Escape)
        session.click(1, 0, RfbButton.Left)
        runCurrent()
        assertTrue("a watcher sends no input", inputFrames().isEmpty())

        session.takeOver()
        runCurrent()
        assertEquals(ScreenSession.Control.Mine, session.control.value)

        session.toggleModifier(ScreenKey.Control)
        session.press(ScreenKey(0x63))
        runCurrent()
        val afterChord = inputFrames()
        assertArrayEquals(
            RfbInputMessage.key(ScreenKey.Control, down = true) +
                RfbInputMessage.key(ScreenKey(0x63), down = true) +
                RfbInputMessage.key(ScreenKey(0x63), down = false) +
                RfbInputMessage.key(ScreenKey.Control, down = false),
            afterChord.toByteArray(),
        )
        assertTrue("the modifier is spent by the key it wrapped", session.latchedModifiers.value.isEmpty())

        session.type("é")
        runCurrent()
        assertArrayEquals(
            RfbInputMessage.key(ScreenKey(0xE9), down = true) +
                RfbInputMessage.key(ScreenKey(0xE9), down = false),
            inputFrames().drop(afterChord.size).toByteArray(),
        )
        session.leave()
    }

    /**
     * The session's scope is `viewModelScope` in the app, which is `Dispatchers.Main.immediate`
     * (#597): called from a pointer handler on the main thread, `launch` starts its body before it
     * returns, and a pump whose send never suspends finishes before the job is assigned. Every
     * gesture after the first still has to reach the socket.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun inputKeepsFlowingWhenTheScopeStartsImmediately() = runTest {
        val calls = FakeCalls()
        // `UnconfinedTestDispatcher` starts a launch inline, like Main.immediate on the main thread.
        val eager = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        val session = ScreenSession(
            profile = PROFILE,
            title = "Work",
            calls = calls,
            scope = eager,
            options = ScreenSession.Options(
                holds = ScreenHoldStore(MemorySecrets()),
                serverKey = SERVER,
                socketFactory = { url ->
                    ScriptedRfbSocket(url, calls::socketEnded).also { calls.sockets += it }
                },
                now = { testScheduler.currentTime },
                backoff = listOf(Duration.ZERO, Duration.ZERO, Duration.ZERO),
            ),
        )
        try {
            session.open()
            val socket = calls.sockets.single()
            socket.feed(rfbHandshake(width = 2, height = 1))
            socket.feed(rfbRawUpdate(width = 2, height = 1, pixels = intArrayOf(RED, GREEN)))
            assertEquals(ScreenSession.Phase.Live, session.phase.value)
            assertEquals(ScreenSession.Control.Bot, session.control.value)

            fun inputFrames(): List<Byte> = socket.sent
                .filter { it.isNotEmpty() && (it[0] == 4.toByte() || it[0] == 5.toByte()) }
                .flatMap { it.toList() }

            session.click(1, 0, RfbButton.Left)
            assertTrue("a watcher sends no input", inputFrames().isEmpty())

            session.takeOver()
            assertEquals(ScreenSession.Control.Mine, session.control.value)

            // The first gesture after Take Over, and every one after it, reaches the host.
            session.click(1, 0, RfbButton.Left)
            val afterFirst = inputFrames()
            assertArrayEquals(
                RfbInputMessage.pointer(1, 0, 0) +
                    RfbInputMessage.pointer(1, 0, RfbButton.Left) +
                    RfbInputMessage.pointer(1, 0, 0),
                afterFirst.toByteArray(),
            )

            session.press(ScreenKey(0x61))
            session.click(0, 0, RfbButton.Left)
            assertArrayEquals(
                RfbInputMessage.key(ScreenKey(0x61), down = true) +
                    RfbInputMessage.key(ScreenKey(0x61), down = false) +
                    RfbInputMessage.pointer(0, 0, 0) +
                    RfbInputMessage.pointer(0, 0, RfbButton.Left) +
                    RfbInputMessage.pointer(0, 0, 0),
                inputFrames().drop(afterFirst.size).toByteArray(),
            )

            // Handing back gates input again: nothing new goes out.
            val beforeHandBack = inputFrames()
            session.handBack()
            assertEquals(ScreenSession.Control.Bot, session.control.value)
            session.click(1, 1, RfbButton.Left)
            session.press(ScreenKey(0x62))
            assertEquals(beforeHandBack, inputFrames())
        } finally {
            eager.cancel()
        }
    }

    /**
     * #613: a touch drag moves the host pointer to the pixel under the finger, move by move,
     * while this phone holds the lease; a tap still clicks where it touched and handing back
     * gates the drag again.
     */
    @Test
    fun aTouchDragMovesTheHostPointerAndOnlyWhileHolding() = runTest {
        val calls = FakeCalls()
        val session = newSession(calls)
        session.open()
        runCurrent()
        val socket = calls.sockets.single()
        socket.feed(rfbHandshake(width = 4, height = 2))
        socket.feed(
            rfbRawUpdate(
                width = 4,
                height = 2,
                pixels = intArrayOf(RED, GREEN, RED, GREEN, RED, GREEN, RED, GREEN),
            ),
        )
        runCurrent()

        fun inputFrames(): List<Byte> = socket.sent
            .filter { it.isNotEmpty() && (it[0] == 4.toByte() || it[0] == 5.toByte()) }
            .flatMap { it.toList() }

        // A watcher's drag sends nothing.
        session.movePointerTo(1, 0)
        runCurrent()
        assertTrue("a watcher sends no pointer moves", inputFrames().isEmpty())

        session.takeOver()
        runCurrent()
        assertEquals(ScreenSession.Control.Mine, session.control.value)

        // A finger drags across the picture: each position is a pointer move on the host.
        for ((x, y) in listOf(1 to 0, 2 to 1, 3 to 1)) {
            session.movePointerTo(x, y)
            runCurrent()
        }
        assertArrayEquals(
            RfbInputMessage.pointer(1, 0, 0) +
                RfbInputMessage.pointer(2, 1, 0) +
                RfbInputMessage.pointer(3, 1, 0),
            inputFrames().toByteArray(),
        )

        // Off the picture stays on its edge, as the trackpad's pointer does.
        session.movePointerTo(99, -5)
        runCurrent()
        assertArrayEquals(
            RfbInputMessage.pointer(3, 0, 0),
            inputFrames().drop(18).toByteArray(),
        )

        // A tap still clicks where it touched: move, press, release.
        val beforeTap = inputFrames().size
        session.click(2, 1, RfbButton.Left)
        runCurrent()
        assertArrayEquals(
            RfbInputMessage.pointer(2, 1, 0) +
                RfbInputMessage.pointer(2, 1, RfbButton.Left) +
                RfbInputMessage.pointer(2, 1, 0),
            inputFrames().drop(beforeTap).toByteArray(),
        )

        // Handing back gates the drag again.
        val beforeHandBack = inputFrames().size
        session.handBack()
        runCurrent()
        session.movePointerTo(0, 0)
        runCurrent()
        assertEquals(beforeHandBack, inputFrames().size)
    }

    private fun TestScope.newSession(
        calls: FakeCalls,
        holds: ScreenHoldStore = ScreenHoldStore(MemorySecrets()),
        idleLimit: Duration = ScreenIdlePolicy.LIMIT,
    ): ScreenSession = ScreenSession(
        profile = PROFILE,
        title = "Work",
        calls = calls,
        // The stream never ends on its own, so it lives in the test's background scope, which
        // `runTest` cancels when the body returns.
        scope = backgroundScope,
        options = ScreenSession.Options(
            holds = holds,
            serverKey = SERVER,
            socketFactory = { url ->
                ScriptedRfbSocket(url, calls::socketEnded).also { calls.sockets += it }
            },
            now = { testScheduler.currentTime },
            idleLimit = idleLimit,
            backoff = listOf(Duration.ZERO, Duration.ZERO, Duration.ZERO),
        ),
    )

    private class MemorySecrets : SecretStore {
        private val values = mutableMapOf<String, String>()

        override fun getString(key: String): String? = values[key]

        override fun putString(key: String, value: String) {
            values[key] = value
        }

        override fun remove(key: String) {
            values.remove(key)
        }

        override fun clearPrefix(prefix: String) {
            values.keys.toList().filter { it.startsWith(prefix) }.forEach(values::remove)
        }

        override fun update(transform: (Map<String, String>) -> Map<String, String>) {
            val updated = transform(values.toMap())
            values.clear()
            values.putAll(updated)
        }
    }

    /** A scripted host: the stock status, the plugin's route, the lease calls and the socket. */
    private class FakeCalls : ScreenHostCalls {
        var botStatus: ScreenStatus = screenStatus()
        var hostStatus: ScreenStatus? = null
        var pluginState: ScreenPlugin.State = ScreenPlugin.State.Live
        var statusFailure: Throwable? = null
        var viewerId: String = "viewer-1"
        var acquireAnswer: (String) -> ScreenLease = { viewer ->
            ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash(viewer))
        }
        var acquireFailure: Throwable? = null
        var releaseAnswer: ScreenLease = ScreenLease(ScreenLease.Holder.Agent, null)
        var releaseFailure: Throwable? = null
        var releaseAnyAnswer: ScreenLease = ScreenLease(ScreenLease.Holder.Agent, null)
        var releaseAnyFailure: Throwable? = null
        var stopFailure: Throwable? = null
        var removeFailure: Throwable? = null
        var startFailure: Throwable? = null

        /** What the host does when it is asked to start; a scripted desktop goes up here. */
        var onStart: () -> Unit = {}

        val starts = mutableListOf<ScreenSource>()

        /** Every start and observe, in the order they went: a start comes before its observe. */
        val callOrder = mutableListOf<String>()
        val observations = mutableListOf<ScreenSource>()
        val acquires = mutableListOf<String>()
        val releases = mutableListOf<List<String>>()
        val releaseAnyCalls = mutableListOf<ScreenSource>()
        /** Every stop, and whether it forced. */
        val stops = mutableListOf<Pair<ScreenSource, Boolean>>()
        /** What the host was asked to do, in order: a removal has to end a hold first. */
        val order = mutableListOf<String>()
        var removals = 0
        val urls = mutableListOf<String>()
        val sockets = mutableListOf<ScriptedRfbSocket>()
        var closeCount = 0

        override suspend fun status(source: ScreenSource): ScreenStatus {
            statusFailure?.let { throw it }
            return if (source == ScreenSource.BotDesktop) botStatus else hostStatus ?: screenStatus()
        }

        override suspend fun start(source: ScreenSource) {
            starts += source
            callOrder += "start"
            startFailure?.let { throw it }
            onStart()
        }

        override suspend fun observe(source: ScreenSource): ScreenObservation {
            observations += source
            callOrder += "observe"
            val state = if (source == ScreenSource.BotDesktop) botStatus else hostStatus ?: screenStatus()
            return ScreenObservation("ticket-1", viewerId, state)
        }

        override fun streamUrl(source: ScreenSource, ticket: String): String =
            "wss://host/stream?ticket=$ticket".also { urls += it }

        override suspend fun acquire(source: ScreenSource, viewerId: String): ScreenLease {
            acquires += viewerId
            acquireFailure?.let { throw it }
            return acquireAnswer(viewerId)
        }

        override suspend fun release(source: ScreenSource, viewerIds: List<String>): ScreenLease {
            releases += viewerIds
            order += "release"
            releaseFailure?.let { throw it }
            return releaseAnswer
        }

        override suspend fun stop(source: ScreenSource, force: Boolean) {
            stops += source to force
            stopFailure?.let { throw it }
        }

        override suspend fun removePlugin() {
            removals += 1
            order += "remove"
            removeFailure?.let { throw it }
        }

        override suspend fun releaseAny(source: ScreenSource): ScreenLease {
            releaseAnyCalls += source
            releaseAnyFailure?.let { throw it }
            return releaseAnyAnswer
        }

        override suspend fun pluginState(): ScreenPlugin.State = pluginState

        override fun jpegDecoder(): RfbJpegDecoder = RfbJpegDecoder { null }

        /**
         * A host's own close, settled the way a host settles it. `4002` is its timer handing the
         * screen back (`ScreenSession.swift:1166`), so the lease every later read reports is the
         * agent's — without this the scripted host would claim a hold it has just ended.
         */
        fun socketEnded(code: Int) {
            if (code != HANDED_BACK) return
            botStatus = botStatus.copy(lease = ScreenLease(ScreenLease.Holder.Agent, null))
        }

        override fun close() {
            closeCount += 1
        }
    }

    private companion object {
        const val PROFILE = "work"
        const val SERVER = "https://host.test"
        const val RED = 0xFFFF0000.toInt()
        const val GREEN = 0xFF00FF00.toInt()
        /** The host closed its stream because its own timer handed the screen back (`RFBClient.swift:5-11`). */
        const val HANDED_BACK = 4002
    }
}

private fun screenStatus(
    supported: Boolean = true,
    installed: Boolean = true,
    running: Boolean = true,
    blocker: String? = null,
    installCommand: String? = null,
    lease: ScreenLease = ScreenLease(ScreenLease.Holder.Agent, null),
    profileKey: String? = "work-key",
): ScreenStatus = ScreenStatus(
    supported = supported,
    installed = installed,
    running = running,
    blocker = blocker,
    installCommand = installCommand,
    lease = lease,
    profileKey = profileKey,
)

private fun hostScreenStatus(): ScreenStatus = ScreenStatus(
    supported = true,
    installed = true,
    running = true,
    blocker = null,
    installCommand = null,
    lease = ScreenLease(ScreenLease.Holder.Agent, null),
    profileKey = null,
    host = ScreenHostFacts(
        refusal = null,
        driverProblem = null,
        lacksAccessibility = false,
        lacksScreenRecording = false,
        isLocked = false,
        canUnlock = false,
    ),
)

