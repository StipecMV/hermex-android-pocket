package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.MessageAttachment
import com.uzairansar.hermex.ui.bots.BotMentions
import com.uzairansar.hermex.ui.bots.BotSummary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The canonical `pending` projection (#235, iOS `HermesChatTurnCoordinator.applyPending`):
 * queued admissions, the one lost turn, and the shapes that must never invent either.
 */
class ChatTurnCoordinatorPendingAdmissionsTest {

    private fun pending(json: String): JsonElement = Json.parseToJsonElement(json)

    @Test
    fun `queued rows keep host order and skip steering and unnamed admissions`() {
        val projection = HermesPendingAdmissions.read(
            pending(
                """
                [
                  {"status":"queued","admission_id":"adm-1","text":"first"},
                  {"status":"queued","admission_id":"adm-steer","text":"steer","steering":true},
                  {"status":"queued","admission_id":"","text":"nameless"},
                  {"status":"queued","text":"no admission"},
                  {"status":"running","admission_id":"adm-running","text":"running"},
                  {"status":"queued","admission_id":"adm-2","text":"second"}
                ]
                """,
            ),
        )

        assertEquals(
            listOf(
                QueuedPrompt(admissionId = "adm-1", text = "first"),
                QueuedPrompt(admissionId = "adm-2", text = "second"),
            ),
            projection?.queuedPrompts,
        )
        assertNull(projection?.lostTurn)
    }

    @Test
    fun `the first unknown admission with a generation is the lost turn`() {
        val projection = HermesPendingAdmissions.read(
            pending(
                """
                [
                  {"status":"unknown","admission_id":"adm-nogen","text":"no generation"},
                  {"status":"unknown","admission_id":"adm-lost","text":"lost prompt","execution_generation":7},
                  {"status":"unknown","admission_id":"adm-later","text":"later lost turn","execution_generation":9}
                ]
                """,
            ),
        )

        assertEquals(
            HostLostAdmission(admissionId = "adm-lost", generation = 7, text = "lost prompt"),
            projection?.lostTurn,
        )
    }

    @Test
    fun `an unknown row without an admission or a generation is not a lost turn`() {
        assertNull(
            HermesPendingAdmissions.read(
                pending(
                    """
                    [
                      {"status":"unknown","text":"no admission","execution_generation":7},
                      {"status":"unknown","admission_id":"adm-no-generation","text":"no generation"},
                      {"status":"unknown","admission_id":"adm-null","execution_generation":null}
                    ]
                    """,
                ),
            )?.lostTurn,
        )
    }

    @Test
    fun `an empty pending array clears both rows`() {
        val projection = HermesPendingAdmissions.read(pending("[]"))

        assertEquals(emptyList<QueuedPrompt>(), projection?.queuedPrompts)
        assertNull(projection?.lostTurn)
    }

    @Test
    fun `an absent or non array pending leaves the shown rows alone`() {
        assertNull(HermesPendingAdmissions.read(null))
        assertNull(HermesPendingAdmissions.read(pending("null")))
        assertNull(HermesPendingAdmissions.read(pending("""{"queued":[]}""")))
    }

    @Test
    fun `non object rows and missing fields decode tolerantly`() {
        val projection = HermesPendingAdmissions.read(
            pending(
                """
                [
                  "not a row",
                  null,
                  3,
                  {"status":"queued","admission_id":"adm-1"},
                  {"status":7,"admission_id":"adm-typed","text":"bad status"},
                  {"status":"queued","admission_id":42,"text":"bad admission"}
                ]
                """,
            ),
        )

        assertEquals(listOf(QueuedPrompt(admissionId = "adm-1", text = "")), projection?.queuedPrompts)
        assertNull(projection?.lostTurn)
    }

    @Test
    fun `a hidden queued admission is not a queued prompt but is kept for Stop`() {
        val projection = HermesPendingAdmissions.read(
            pending(
                """
                [
                  {"status":"queued","admission_id":"adm-1","text":"visible"},
                  {"status":"queued","admission_id":"adm-hidden","text":"[widget intent]","display_kind":"hidden"},
                  {"status":"queued","admission_id":"adm-hidden-nameless","display_kind":"hidden"},
                  {"status":"queued","admission_id":"adm-2","text":"second","display_kind":"hidden"}
                ]
                """,
            ),
        )

        assertEquals(
            listOf(QueuedPrompt(admissionId = "adm-1", text = "visible")),
            projection?.queuedPrompts,
        )
        assertEquals(
            listOf("adm-hidden", "adm-hidden-nameless", "adm-2"),
            projection?.hiddenQueuedAdmissionIds,
        )
        assertNull(projection?.lostTurn)
    }

    @Test
    fun `a hidden unknown admission still surfaces as the lost turn`() {
        val projection = HermesPendingAdmissions.read(
            pending(
                """
                [
                  {"status":"unknown","admission_id":"adm-lost","text":"lost","execution_generation":3,"display_kind":"hidden"}
                ]
                """,
            ),
        )

        assertEquals(
            HostLostAdmission(admissionId = "adm-lost", generation = 3, text = "lost"),
            projection?.lostTurn,
        )
        assertEquals(emptyList<String>(), projection?.hiddenQueuedAdmissionIds)
    }

    @Test
    fun `queued rows keep the controls their pending row lists`() {
        val projection = HermesPendingAdmissions.read(
            pending(
                """
                [
                  {"status":"queued","admission_id":"adm-1","text":"Then the tests","controls":["steer","replace"]},
                  {"status":"queued","admission_id":"adm-2","text":"And the docs","controls":["steer","future",7,null]},
                  {"status":"queued","admission_id":"adm-3","text":"plain","controls":"steer"},
                  {"status":"queued","admission_id":"adm-4","text":"no controls"}
                ]
                """,
            ),
        )

        assertEquals(
            listOf(
                QueuedPrompt(
                    admissionId = "adm-1",
                    text = "Then the tests",
                    rawText = "Then the tests",
                    controls = setOf("steer", "replace"),
                ),
                QueuedPrompt(
                    admissionId = "adm-2",
                    text = "And the docs",
                    rawText = "And the docs",
                    controls = setOf("steer", "future"),
                ),
                QueuedPrompt(admissionId = "adm-3", text = "plain", rawText = "plain"),
                QueuedPrompt(admissionId = "adm-4", text = "no controls", rawText = "no controls"),
            ),
            projection?.queuedPrompts,
        )
    }

    @Test
    fun `queued rows take the chips of the photos their canonical send carried`() {
        val chips = listOf(
            MessageAttachment(name = "photo.jpg", path = "/h/photo.jpg", mime = "image/jpeg", isImage = true),
        )
        val projection = HermesPendingAdmissions.read(
            pending(
                """
                [
                  {"status":"queued","admission_id":"adm-1","text":""},
                  {"status":"queued","admission_id":"adm-2","text":"other"}
                ]
                """,
            ),
            mapOf("adm-1" to chips),
        )

        assertEquals(listOf(chips, emptyList()), projection?.queuedPrompts?.map { it.images })
        // A `pending` read without the in-memory chips still lists the prompt, without photos.
        assertEquals(
            listOf(emptyList<MessageAttachment>()),
            HermesPendingAdmissions.read(pending("""[{"status":"queued","admission_id":"adm-1","text":""}]"""))
                ?.queuedPrompts?.map { it.images },
        )
    }

    private val mentions = BotMentions(
        roster = listOf(
            BotSummary(
                id = "research",
                name = "research",
                description = null,
                model = null,
                isActive = false,
                isDefault = false,
            ),
        ),
        excluding = "dev",
    )

    @Test
    fun `queued and lost prompts hide the resolved mentions note but keep the raw row text`() {
        val typed = "summarize @research please"
        val sent = typed + mentions.annotation(typed)
        val projection = HermesPendingAdmissions.read(
            JsonArray(
                listOf(
                    buildJsonObject {
                        put("status", "queued")
                        put("admission_id", "adm-1")
                        put("text", sent)
                    },
                    buildJsonObject {
                        put("status", "unknown")
                        put("admission_id", "adm-lost")
                        put("execution_generation", 3)
                        put("text", sent)
                    },
                ),
            ),
        )

        assertEquals(typed, projection?.queuedPrompts?.single()?.text)
        assertEquals(sent, projection?.queuedPrompts?.single()?.rawText)
        assertEquals(typed, projection?.lostTurn?.text)
    }

    @Test
    fun `a queued prompt whose own text only looks like a mention note stays as typed`() {
        val typed = "summarize @research please\n\n[@mentions resolved from the Bot Mode roster — " +
            "the user is referring to: @research = agent profile \"other\"]"
        val projection = HermesPendingAdmissions.read(
            JsonArray(
                listOf(
                    buildJsonObject {
                        put("status", "queued")
                        put("admission_id", "adm-1")
                        put("text", typed)
                    },
                ),
            ),
        )

        assertEquals(typed, projection?.queuedPrompts?.single()?.text)
        assertEquals(typed, projection?.queuedPrompts?.single()?.rawText)
    }
}
