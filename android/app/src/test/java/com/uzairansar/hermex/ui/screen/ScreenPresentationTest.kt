package com.uzairansar.hermex.ui.screen

import com.uzairansar.hermex.data.screen.ScreenSession
import com.uzairansar.hermex.data.screen.ScreenSource
import com.uzairansar.hermex.ui.localization.AndroidLocalizationCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the Screen shows for each of iOS `ScreenSession.Phase`'s sixteen states
 * (`ScreenSession.swift:298-329`), ported as `ScreenView.content`'s switch
 * (`ScreenView.swift:115-214`).
 *
 * Every state's copy is checked against the localization catalogue: a notice whose key the
 * catalogue lacks would ship English to all eighteen locales, and this test is where that is
 * caught without rendering the screen.
 */
class ScreenPresentationTest {

    /** All sixteen states, one instance of each variant (`Phase` has 16 cases). */
    private val everyPhase: List<ScreenSession.Phase> = listOf(
        ScreenSession.Phase.Connecting,
        ScreenSession.Phase.Live,
        ScreenSession.Phase.Reconnecting,
        ScreenSession.Phase.Stopped,
        ScreenSession.Phase.Starting,
        ScreenSession.Phase.Blocked("Not enough memory"),
        ScreenSession.Phase.NeedsPackages(null),
        ScreenSession.Phase.NeedsPackages("apt install xfce4 xserver-xorg"),
        ScreenSession.Phase.PluginNotInstalled,
        ScreenSession.Phase.PluginBusy,
        ScreenSession.Phase.PluginNeedsRestart(canRestart = false),
        ScreenSession.Phase.PluginNeedsRestart(canRestart = true),
        ScreenSession.Phase.PluginFailed,
        ScreenSession.Phase.HostRefused("Windows needs its screen-sharing opt-in"),
        ScreenSession.Phase.DriverProblem("capture backend unavailable"),
        ScreenSession.Phase.PermissionsMissing(accessibility = true, screenRecording = true),
        ScreenSession.Phase.Unavailable,
        ScreenSession.Phase.Failed,
    )

    @Test
    fun `every phase either draws the picture or shows copy from the catalogue`() {
        assertEquals("the sixteen phases, variants included", 18, everyPhase.size)

        everyPhase.forEach { phase ->
            val notice = screenNoticeFor(phase)
            if (phase is ScreenSession.Phase.Live || phase is ScreenSession.Phase.Reconnecting) {
                assertNull("${phase::class.simpleName} draws the canvas", notice)
            } else {
                assertNotNull("${phase::class.simpleName} needs a notice", notice)
                assertCatalogueBacked(notice!!)
            }
        }
    }

    @Test
    fun `connecting shows the notice only until a picture arrives`() {
        val connecting = screenNoticeFor(ScreenSession.Phase.Connecting)

        assertEquals("Connecting", connecting?.title)
        assertNull("iOS offers no action while connecting", connecting?.message)
        assertFalse("iOS's Connecting notice has no Check Again", connecting?.canCheckAgain == true)
    }

    @Test
    fun `the hosts own words are shown verbatim, never as a catalogue key`() {
        everyPhase.mapNotNull { phase -> screenNoticeFor(phase)?.let { phase to it } }
            .forEach { (phase, notice) ->
                val detail = notice.detail ?: return@forEach
                val hostWords = when (phase) {
                    is ScreenSession.Phase.Blocked -> phase.reason
                    is ScreenSession.Phase.HostRefused -> phase.message
                    is ScreenSession.Phase.DriverProblem -> phase.message
                    else -> null
                }
                assertEquals("${phase::class.simpleName} passes the host's words through", hostWords, detail)
                assertNull(
                    "${phase::class.simpleName}'s detail must not be a catalogue key",
                    AndroidLocalizationCatalog.resourceId(detail),
                )
            }
    }

    @Test
    fun `a host that can start offers no start this build cannot honour`() {
        val stopped = screenNoticeFor(ScreenSession.Phase.Stopped)
        val starting = screenNoticeFor(ScreenSession.Phase.Starting)

        assertEquals("Screen is off", stopped?.title)
        assertTrue("Check Again re-reads a screen started elsewhere", stopped?.canCheckAgain == true)
        assertEquals("Starting the screen", starting?.title)
        assertFalse("starting has nothing to retry", starting?.canCheckAgain == true)
    }

    @Test
    fun `a missing desktop names the host's install command`() {
        val withCommand = screenNoticeFor(ScreenSession.Phase.NeedsPackages("apt install xfce4"))
        val withoutCommand = screenNoticeFor(ScreenSession.Phase.NeedsPackages(null))

        assertEquals("apt install xfce4", withCommand?.command)
        assertEquals(
            "This Linux host needs a few packages. Run this on the host:",
            withCommand?.message,
        )
        assertNull(withoutCommand?.command)
        assertEquals(
            "This Linux host needs a few packages, and has no package manager Hermes knows.",
            withoutCommand?.message,
        )
    }

    @Test
    fun `only the permissions the host lacks are named`() {
        val both = screenNoticeFor(
            ScreenSession.Phase.PermissionsMissing(accessibility = true, screenRecording = true),
        )
        val recordingOnly = screenNoticeFor(
            ScreenSession.Phase.PermissionsMissing(accessibility = false, screenRecording = true),
        )

        assertEquals(listOf("Accessibility", "Screen Recording"), both?.permissions)
        assertEquals(listOf("Screen Recording"), recordingOnly?.permissions)
    }

    @Test
    fun `the driver state carries its own diagnostic command`() {
        val notice = screenNoticeFor(ScreenSession.Phase.DriverProblem("no capture backend"))

        assertEquals("hermes computer-use doctor", notice?.command)
        assertEquals("no capture backend", notice?.detail)
        assertEquals("Run this on the host to see what's wrong.", notice?.footnote)
    }

    @Test
    fun `a restart the host cannot route is not offered`() {
        val cannot = screenNoticeFor(ScreenSession.Phase.PluginNeedsRestart(canRestart = false))

        assertEquals("Restart Hermes to finish", cannot?.title)
        assertEquals(
            "The plugin is installed. Restart the dashboard on the host, then check again.",
            cannot?.message,
        )
        assertTrue("reading again is the only way forward this build has", cannot?.canCheckAgain == true)
    }

    @Test
    fun `a stale takeover is cleared only where control can be read without a stream`() {
        listOf(
            ScreenSession.Phase.PluginNotInstalled,
            ScreenSession.Phase.PluginNeedsRestart(canRestart = false),
            ScreenSession.Phase.PluginFailed,
            ScreenSession.Phase.HostRefused("no screen"),
            ScreenSession.Phase.DriverProblem("no capture"),
            ScreenSession.Phase.PermissionsMissing(accessibility = true, screenRecording = false),
        ).forEach { phase ->
            assertTrue(
                "${phase::class.simpleName} offers the force Hand Back, as iOS's staleTakeover does",
                screenNoticeFor(phase)?.allowsForceHandBack == true,
            )
        }
        listOf(
            ScreenSession.Phase.Connecting,
            ScreenSession.Phase.Stopped,
            ScreenSession.Phase.Starting,
            ScreenSession.Phase.Blocked("too little memory"),
            ScreenSession.Phase.NeedsPackages(null),
            ScreenSession.Phase.PluginBusy,
            ScreenSession.Phase.Unavailable,
            ScreenSession.Phase.Failed,
        ).forEach { phase ->
            assertFalse(
                "${phase::class.simpleName} has no takeover to clear",
                screenNoticeFor(phase)?.allowsForceHandBack == true,
            )
        }
    }

    @Test
    fun `the pill names whose control it is, a reconnect first`() {
        assertEquals(
            "Reconnecting",
            screenStatusLabel(ScreenSession.Phase.Reconnecting, ScreenSession.Control.Mine),
        )
        assertEquals(
            "You have control",
            screenStatusLabel(ScreenSession.Phase.Live, ScreenSession.Control.Mine),
        )
        assertEquals(
            "Another session holds control",
            screenStatusLabel(ScreenSession.Phase.Live, ScreenSession.Control.Other),
        )
        assertEquals(
            "Bot in control",
            screenStatusLabel(ScreenSession.Phase.Live, ScreenSession.Control.Bot),
        )
        listOf(
            "Reconnecting", "You have control", "Another session holds control", "Bot in control",
        ).forEach { assertCatalogueKey(it) }
    }

    @Test
    fun `every notice line is copy the catalogue knows`() {
        ScreenSession.Notice.entries.forEach { notice ->
            val line = screenNoticeLine(notice)
            assertNotNull("${notice.name} has a line", line)
            assertCatalogueKey(line!!)
        }
        assertNull("nothing happened, nothing is said", screenNoticeLine(null))
    }

    @Test
    fun `the header names which desktop this is`() {
        assertEquals("Bot desktop", screenSubtitle(ScreenSource.BotDesktop))
        assertEquals("This computer's real desktop", screenSubtitle(ScreenSource.HostDesktop))
        assertCatalogueKey(screenSubtitle(ScreenSource.BotDesktop))
        assertCatalogueKey(screenSubtitle(ScreenSource.HostDesktop))
    }

    private fun assertCatalogueBacked(notice: ScreenNoticeState) {
        assertCatalogueKey(notice.title)
        notice.message?.let(::assertCatalogueKey)
        notice.footnote?.let(::assertCatalogueKey)
        notice.permissions.forEach(::assertCatalogueKey)
    }

    private fun assertCatalogueKey(key: String) {
        assertNotNull("the catalogue has no entry for \"$key\"", AndroidLocalizationCatalog.resourceId(key))
    }
}
