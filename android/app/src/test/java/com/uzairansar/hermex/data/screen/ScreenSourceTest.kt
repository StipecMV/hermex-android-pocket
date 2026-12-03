package com.uzairansar.hermex.data.screen

import com.uzairansar.hermex.core.network.Endpoint
import com.uzairansar.hermex.transport.HermesCalls
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesUpgradePass
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Each screen kind's calls, as iOS `ScreenSource` builds them (`ScreenSession.swift:105-223`):
 * a bot's desktop over gateway `display.*`, the hermex-screen plugin over the dashboard's
 * `/api/plugins/hermex-screen/...` routes. Nothing here sends — slice 3 owns the transport — so
 * the tests read the shapes.
 */
class ScreenSourceTest {
    @Test
    fun eachKindKnowsItsWireNameSoASavedHoldGoesTheRightWay() {
        assertEquals("botDesktop", ScreenSource.BotDesktop.wireName)
        assertEquals("hostDesktop", ScreenSource.HostDesktop.wireName)
    }

    @Test
    fun statusIsAGatewayCallForABotAndAPluginGetForAHost() {
        assertEquals(
            ScreenRequest.Gateway(HermesMethod.DisplayStatus, HermesCalls.displayStatus("work")),
            ScreenSource.BotDesktop.statusRequest("work"),
        )
        assertEquals(
            ScreenRequest.Rest(ScreenSource.HTTP_GET, Endpoint.ScreenStatus),
            ScreenSource.HostDesktop.statusRequest("work"),
        )
    }

    @Test
    fun observeSendsTheViewerIdOnlyWhenTheBotConnectionHasOne() {
        assertEquals(
            ScreenRequest.Gateway(HermesMethod.DisplayObserve, HermesCalls.displayObserve("work")),
            ScreenSource.BotDesktop.observeRequest("work"),
        )
        assertEquals(
            ScreenRequest.Gateway(HermesMethod.DisplayObserve, HermesCalls.displayObserve("work", "v-1")),
            ScreenSource.BotDesktop.observeRequest("work", "v-1"),
        )
        assertEquals(
            ScreenRequest.Rest(ScreenSource.HTTP_POST, Endpoint.ScreenObserve, JsonObject(emptyMap())),
            ScreenSource.HostDesktop.observeRequest("work"),
        )
    }

    @Test
    fun acquireNamesTheViewerIdOnBothKinds() {
        assertEquals(
            ScreenRequest.Gateway(HermesMethod.DisplayLeaseAcquire, HermesCalls.displayLeaseAcquire("work", "v-1")),
            ScreenSource.BotDesktop.acquireRequest("work", "v-1"),
        )
        assertEquals(
            ScreenRequest.Rest(
                ScreenSource.HTTP_POST,
                Endpoint.ScreenLeaseAcquire,
                json("""{"viewer_id":"v-1"}"""),
            ),
            ScreenSource.HostDesktop.acquireRequest("work", "v-1"),
        )
    }

    @Test
    fun handBackClearsAnyHolderWithForceOnBothKinds() {
        assertEquals(
            ScreenRequest.Gateway(HermesMethod.DisplayLeaseRelease, HermesCalls.displayLeaseRelease("work")),
            ScreenSource.BotDesktop.releaseAnyRequest("work"),
        )
        val plugin = ScreenSource.HostDesktop.releaseAnyRequest("work") as ScreenRequest.Rest
        assertEquals(Endpoint.ScreenLeaseRelease, plugin.endpoint)
        assertEquals(ScreenSource.HTTP_POST, plugin.httpMethod)
        assertEquals(json("""{"force":true}"""), plugin.body)
    }

    @Test
    fun aReleaseOfAHoldNamesEachOfItsIdsInOrderWithForce() {
        val hold = ScreenHold(listOf("old", "new"), true, 0, ScreenSource.BotDesktop)

        assertEquals(
            listOf("old", "new").map { id ->
                ScreenRequest.Gateway(HermesMethod.DisplayLeaseRelease, HermesCalls.displayLeaseRelease("work", id))
            },
            ScreenSource.BotDesktop.releaseRequests(hold, "work"),
        )
        assertEquals(
            listOf(json("""{"force":true,"viewer_id":"old"}"""), json("""{"force":true,"viewer_id":"new"}""")),
            ScreenSource.HostDesktop.releaseRequests(hold, "work").map { (it as ScreenRequest.Rest).body },
        )
    }

    @Test
    fun thePluginFallbackReleasesEveryOtherProfileThenItsOwnLast() {
        val requests = ScreenSource.HostDesktop.releaseFallbackRequests("work", "v-1", listOf("work", "chat", "work"))

        assertEquals(
            listOf("chat", "work").map { profile ->
                ScreenRequest.Gateway(HermesMethod.DisplayLeaseRelease, HermesCalls.displayLeaseRelease(profile, "v-1"))
            },
            requests,
        )
    }

    @Test
    fun theFallbackRosterIsProfilesListWithoutSessions() {
        assertEquals(
            ScreenRequest.Gateway(
                HermesMethod.ProfilesList,
                json("""{"include_sessions":false}"""),
            ),
            ScreenSource.rosterRequest(),
        )
    }

    @Test
    fun startAndStopAreGatewayCallsOnEitherKindAndStopForcesOnlyWhenAsked() {
        listOf(ScreenSource.BotDesktop, ScreenSource.HostDesktop).forEach { source ->
            assertEquals(
                ScreenRequest.Gateway(HermesMethod.DisplayStart, HermesCalls.displayStart("work")),
                source.startRequest("work"),
            )
            assertEquals(
                ScreenRequest.Gateway(HermesMethod.DisplayStop, HermesCalls.displayStop("work")),
                source.stopRequest("work", force = false),
            )
            assertEquals(
                ScreenRequest.Gateway(HermesMethod.DisplayStop, HermesCalls.displayStop("work", force = true)),
                source.stopRequest("work", force = true),
            )
        }
    }

    @Test
    fun aBotStreamIsTheDisplayTicketAndAPluginStreamAlsoNeedsTheDashboardPass() {
        val bot = ScreenSource.BotDesktop.streamUrl("https://host", "t-1")
        assertEquals("wss://host/api/display/ws?display_ticket=t-1", bot)

        val plugin = ScreenSource.HostDesktop.streamUrl("https://host", "st-1", HermesUpgradePass.Ticket("dk"))
        assertEquals("wss://host/api/plugins/hermex-screen/stream?ticket=dk&stream_ticket=st-1", plugin)
        assertEquals(
            "wss://host/api/plugins/hermex-screen/stream?token=pw&stream_ticket=st-1",
            ScreenSource.HostDesktop.streamUrl("https://host", "st-1", HermesUpgradePass.PageToken("pw")),
        )
        assertNull(ScreenSource.HostDesktop.streamUrl("https://host", "st-1"))
    }

    @Test
    fun thePluginRoutesAreTheDashboardsOwnPaths() {
        assertEquals("/api/plugins/hermex-screen/capabilities", Endpoint.ScreenCapabilities.path)
        assertEquals("/api/plugins/hermex-screen/status", Endpoint.ScreenStatus.path)
        assertEquals("/api/plugins/hermex-screen/observe", Endpoint.ScreenObserve.path)
        assertEquals("/api/plugins/hermex-screen/lease/acquire", Endpoint.ScreenLeaseAcquire.path)
        assertEquals("/api/plugins/hermex-screen/lease/release", Endpoint.ScreenLeaseRelease.path)
    }

    private fun json(raw: String): JsonObject =
        com.uzairansar.hermex.core.network.HermesJson.parseToJsonElement(raw) as JsonObject
}
