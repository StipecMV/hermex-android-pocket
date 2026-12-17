package com.uzairansar.hermex.data.repository

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS `hermesStates` / `hermesWaitingRuntimes` parsing (#1874). */
class HermesSessionActivityTest {
    private fun parse(json: String) =
        HermesActiveListReply.parse(Json.parseToJsonElement(json).jsonObject)

    @Test
    fun waitingOutranksWorkingAndKeepsTheRuntimeForAnApprovalProbe() {
        val (states, waiting) = parse(
            """
            {"sessions":[
              {"id":"rt-1","session_key":"open","status":"working"},
              {"id":"rt-2","session_key":"other","status":"working"},
              {"id":"rt-3","session_key":"other","status":"waiting"},
              {"id":"rt-4","session_key":"finished","status":"idle"},
              {"session_key":"blank-status"}
            ]}
            """.trimIndent(),
        )

        assertEquals(mapOf("open" to HermesLiveStatus.Working, "other" to HermesLiveStatus.Waiting), states)
        assertEquals(listOf(HermesActiveWaiting("other", "rt-3")), waiting)
    }

    @Test
    fun aWaitingStatusWithoutARuntimeStillShowsInput() {
        val (states, waiting) = parse("""{"sessions":[{"session_key":"other","status":"waiting"}]}""")

        assertEquals(mapOf("other" to HermesLiveStatus.Waiting), states)
        assertTrue(waiting.isEmpty())
    }
}
