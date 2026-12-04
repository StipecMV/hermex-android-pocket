package com.uzairansar.hermex.transport

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The six `display.*` calls a bot's screen makes, exactly as iOS builds them
 * (`HermesCall.swift:549-554`, params `:670-684`, validity `:917-924`). Two keys are conditional
 * and the difference matters to the host: `display.stop` carries `force` only when forcing, while
 * `display.lease.release` always carries it.
 */
class ScreenCallsTest {
    @Test
    fun theSixMethodsAreTheNamesTheGatewayAnswers() {
        assertEquals("display.status", HermesMethod.DisplayStatus)
        assertEquals("display.observe", HermesMethod.DisplayObserve)
        assertEquals("display.lease.acquire", HermesMethod.DisplayLeaseAcquire)
        assertEquals("display.lease.release", HermesMethod.DisplayLeaseRelease)
        assertEquals("display.start", HermesMethod.DisplayStart)
        assertEquals("display.stop", HermesMethod.DisplayStop)
    }

    @Test
    fun statusAndStartNameOnlyTheProfile() {
        assertEquals("""{"profile":"work"}""", HermesCalls.displayStatus("work").toString())
        assertEquals("""{"profile":"work"}""", HermesCalls.displayStart("work").toString())
    }

    @Test
    fun observeLeavesTheViewerIdOutUntilTheConnectionHasOne() {
        assertEquals("""{"profile":"work"}""", HermesCalls.displayObserve("work").toString())
        assertEquals(
            """{"profile":"work","viewer_id":"v-1"}""",
            HermesCalls.displayObserve("work", "v-1").toString(),
        )
    }

    @Test
    fun acquireAlwaysNamesBothProfileAndViewer() {
        assertEquals(
            """{"profile":"work","viewer_id":"v-1"}""",
            HermesCalls.displayLeaseAcquire("work", "v-1").toString(),
        )
    }

    @Test
    fun releaseAlwaysForcesWhetherOrNotItNamesAnId() {
        assertEquals(
            """{"profile":"work","force":true}""",
            HermesCalls.displayLeaseRelease("work").toString(),
        )
        assertEquals(
            """{"profile":"work","force":true,"viewer_id":"v-1"}""",
            HermesCalls.displayLeaseRelease("work", "v-1").toString(),
        )
    }

    @Test
    fun stopCarriesForceOnlyWhenForcing() {
        assertEquals("""{"profile":"work"}""", HermesCalls.displayStop("work").toString())
        assertEquals("""{"profile":"work"}""", HermesCalls.displayStop("work", false).toString())
        assertEquals("""{"profile":"work","force":true}""", HermesCalls.displayStop("work", true).toString())
    }

    @Test
    fun pluginsRemoveNamesItsProfileAndThePlugin() {
        assertEquals("plugins.manage", HermesMethod.PluginsManage)
        assertEquals(
            """{"action":"remove","profile":"work","name":"hermex-screen"}""",
            HermesCalls.pluginsRemove("work", "hermex-screen").toString(),
        )
    }

    @Test
    fun noCallSendsAJsonNullForAnAbsentViewer() {
        listOf(
            HermesCalls.displayObserve("work"),
            HermesCalls.displayLeaseRelease("work"),
            HermesCalls.displayStop("work"),
        ).forEach { params: JsonObject ->
            assertFalse(params.toString().contains("null"))
            assertFalse(params.containsKey("viewer_id"))
        }
    }

    @Test
    fun aBlankProfileIsInadmissibleEverywhere() {
        listOf(
            HermesMethod.DisplayStatus,
            HermesMethod.DisplayObserve,
            HermesMethod.DisplayLeaseAcquire,
            HermesMethod.DisplayLeaseRelease,
            HermesMethod.DisplayStart,
            HermesMethod.DisplayStop,
        ).forEach { method ->
            assertFalse(method, HermesCalls.isDisplayCallAdmissible(method, ""))
            assertFalse(method, HermesCalls.isDisplayCallAdmissible(method, "", "v-1"))
        }
        assertTrue(HermesCalls.isDisplayCallAdmissible(HermesMethod.DisplayStatus, "work"))
    }

    @Test
    fun acquireNeedsAViewerIdTheOthersMayOmitButNotBlank() {
        assertFalse(HermesCalls.isDisplayCallAdmissible(HermesMethod.DisplayLeaseAcquire, "work"))
        assertFalse(HermesCalls.isDisplayCallAdmissible(HermesMethod.DisplayLeaseAcquire, "work", ""))
        assertTrue(HermesCalls.isDisplayCallAdmissible(HermesMethod.DisplayLeaseAcquire, "work", "v-1"))

        listOf(HermesMethod.DisplayObserve, HermesMethod.DisplayLeaseRelease).forEach { method ->
            assertTrue(method, HermesCalls.isDisplayCallAdmissible(method, "work"))
            assertTrue(method, HermesCalls.isDisplayCallAdmissible(method, "work", "v-1"))
            assertFalse(method, HermesCalls.isDisplayCallAdmissible(method, "work", ""))
        }
    }

    @Test
    fun aMethodThatIsNotADisplayCallIsNeverAdmissible() {
        assertFalse(HermesCalls.isDisplayCallAdmissible(HermesMethod.SessionList, "work"))
    }

    @Test
    fun theFailureCodesAreTheHostsOwn() {
        assertEquals(-32601, HermesCalls.ERROR_METHOD_NOT_FOUND)
        assertEquals(5300, HermesCalls.ERROR_DISPLAY)
    }
}
