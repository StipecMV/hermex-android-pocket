package com.uzairansar.hermex.data.screen

import com.uzairansar.hermex.core.network.Endpoint
import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * `GET /capabilities`' answer, classified by status and then by the body's own words (iOS
 * `HermexScreenPlugin.State`, `ScreenSession.swift:232-257`, reading
 * `HermexPushPlugin.missingRoute`, `HermexPushPairing.swift:56-61`). Null means the host said
 * neither — iOS throws `BotFailure.rejected(status)` there rather than guessing.
 */
class ScreenPluginStateTest {
    @Test
    fun anySuccessMeansTheRoutesAreLive() {
        assertEquals(ScreenPlugin.State.Live, ScreenPlugin.State.from(200, objectOf()))
        assertEquals(ScreenPlugin.State.Live, ScreenPlugin.State.from(204, objectOf()))
        assertEquals(ScreenPlugin.State.Live, ScreenPlugin.State.from(201, body("""{"detail":"anything"}""")))
    }

    @Test
    fun theDashboardsPluginNotFoundMeansOffOrNotInstalled() {
        assertEquals(
            ScreenPlugin.State.NotInstalled,
            ScreenPlugin.State.from(404, body("""{"detail":"Plugin not found"}""")),
        )
    }

    @Test
    fun aCatchAll404MeansEnabledButNeverMounted() {
        assertEquals(
            ScreenPlugin.State.NotMounted,
            ScreenPlugin.State.from(404, body("""{"detail":"No such API endpoint: /api/plugins/hermex-screen/status"}""")),
        )
        assertEquals(
            ScreenPlugin.State.NotMounted,
            ScreenPlugin.State.from(404, body("""{"error":"Headless backend does not serve plugins"}""")),
        )
    }

    @Test
    fun fastapisBareNotFoundMeansANewerHostFailedToLoadIt() {
        assertEquals(
            ScreenPlugin.State.FailedToLoad,
            ScreenPlugin.State.from(404, body("""{"detail":"Not Found"}""")),
        )
    }

    @Test
    fun a404ThatExplainsNothingIsNoAnswer() {
        assertNull(ScreenPlugin.State.from(404, objectOf()))
        assertNull(ScreenPlugin.State.from(404, noBody))
        assertNull(ScreenPlugin.State.from(404, body("""{"detail":"something else"}""")))
        assertNull(ScreenPlugin.State.from(404, body("""{"detail":7}""")))
    }

    @Test
    fun anotherStatusIsNoAnswerEvenWhenTheBodySoundsLikeOne() {
        assertNull(ScreenPlugin.State.from(500, objectOf()))
        assertNull(ScreenPlugin.State.from(500, body("""{"detail":"Plugin not found"}""")))
        assertNull(ScreenPlugin.State.from(403, objectOf()))
        assertNull(ScreenPlugin.State.from(418, body("""{"detail":"Not Found"}""")))
    }

    @Test
    fun aRawHttpBodyClassifiesTheSameWayAsADecodedOne() {
        assertEquals(
            ScreenPlugin.State.NotInstalled,
            ScreenPlugin.State.from(404, """{"detail":"Plugin not found"}"""),
        )
        assertEquals(
            ScreenPlugin.State.FailedToLoad,
            ScreenPlugin.State.from(404, """{"detail":"Not Found"}"""),
        )
        assertNull(ScreenPlugin.State.from(404, "<html>Not Found</html>"))
        assertNull(ScreenPlugin.State.from(404, noRawBody))
    }

    @Test
    fun capabilitiesIsAGetOfThePluginsOwnRoute() {
        assertEquals(
            ScreenRequest.Rest(ScreenSource.HTTP_GET, Endpoint.ScreenCapabilities),
            ScreenPlugin.capabilitiesRequest(),
        )
    }

    @Test
    fun thePluginIsThePinnedInstall() {
        assertEquals("hermex-screen", ScreenPlugin.NAME)
        assertEquals("uzairansaruzi/hermex-screen", ScreenPlugin.INSTALL_IDENTIFIER)
        assertEquals(40, ScreenPlugin.PINNED_COMMIT.length)
    }

    private fun objectOf(): JsonObject = buildJsonObject { put("ok", true) }

    private fun body(raw: String): JsonObject = HermesJson.parseToJsonElement(raw) as JsonObject

    /** Typed nulls: `from` has both a `JsonObject?` and a `String?` overload. */
    private val noBody: JsonObject? = null
    private val noRawBody: String? = null
}
