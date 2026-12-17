package com.uzairansar.hermex.data.repository

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class HermesRosterReplyTest {
    @Test
    fun readsSessionIdsWithLiveSubagentsOrBackgroundProcesses() {
        val reply = Json.parseToJsonElement(
            """
            {"sessions": [
              {"session_id": "subagents", "subagents": 2, "background": 0},
              {"session_id": "background", "subagents": 0, "background": 1},
              {"session_id": "both", "subagents": 1, "background": 3},
              {"session_id": "idle", "subagents": 0, "background": 0},
              {"session_id": "", "subagents": 1, "background": 1},
              {"subagents": 1, "background": 1},
              {"session_id": "strings", "subagents": "2", "background": null}
            ]}
            """.trimIndent(),
        ).jsonObject

        assertEquals(
            setOf("subagents", "background", "both", "strings"),
            HermesRosterReply.workingSessionIds(reply),
        )
    }

    @Test
    fun aReplyWithoutSessionsMarksNothing() {
        assertEquals(emptySet<String>(), HermesRosterReply.workingSessionIds(JsonObject(emptyMap())))
    }
}
