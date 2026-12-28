package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #675: `model.options` builds every provider's catalog (~2.5 s on this host, 3313
 * OmniRoute rows) and was cut at the 3 s light-call timeout — the picker then had an empty
 * catalog (Favorites only, all "Not available"). The call now has its own longer bound and a
 * failed first read can be retried.
 */
class HermesComposerCatalogTimeoutTest {

    private fun lightAnswers(method: String, id: Long): HermesServerFrame? = when (method) {
        HermesMethod.ProfilesList -> HermesServerFrame.Response(
            id = id,
            result = buildJsonObject { put("profiles", JsonArray(emptyList())) },
        )
        HermesMethod.ProjectsTree -> HermesServerFrame.Response(
            id = id,
            result = buildJsonObject { put("projects", JsonArray(emptyList())) },
        )
        HermesMethod.CommandsCatalog -> HermesServerFrame.Response(
            id = id,
            result = buildJsonObject { put("pairs", JsonArray(emptyList())) },
        )
        else -> null
    }

    private fun catalogAnswer(id: Long): HermesServerFrame = HermesServerFrame.Response(
        id = id,
        result = buildJsonObject {
            put("model", "personal-go")
            put("provider", "omniroute")
            put(
                "providers",
                JsonArray(
                    listOf(
                        buildJsonObject {
                            put("slug", "omniroute")
                            put("authenticated", true)
                            put("is_user_defined", true)
                            put("models", JsonArray(listOf(JsonPrimitive("personal-go"))))
                        },
                    ),
                ),
            )
        },
    )

    @Test
    fun modelOptionsWaitsItsOwnLongerTimeoutNotTheLightCallTimeout() = runBlocking {
        val transport = FakeChatHostTransport()
        transport.answer = { method, id -> lightAnswers(method, id) } // ModelOptions never answers
        val config = HermesSocketChatConfig(
            openTransport = { transport },
            timeoutMillis = 5_000,
            callTimeoutMillis = 120,
            modelOptionsTimeoutMillis = 700,
        )
        val startedAt = System.nanoTime()
        val read = async(start = CoroutineStart.UNDISPATCHED) {
            config.read(profileHint = "personal", sessionId = "session-1")
        }
        transport.ready(canonical = true)
        val snapshot = read.await()
        val elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000

        assertEquals(emptyList<Any>(), snapshot.models)
        assertTrue(
            "model.options must wait its own timeout, not the 120 ms call timeout (waited $elapsedMillis ms)",
            elapsedMillis >= 600,
        )
        assertTrue("the read stays bounded (waited $elapsedMillis ms)", elapsedMillis < 3_000)
    }

    @Test
    fun aSecondReadAfterABusyHostFillsTheCatalog() = runBlocking {
        var attempts = 0
        val answer: (String, Long) -> HermesServerFrame? = { method, id ->
            if (method != HermesMethod.ModelOptions) {
                lightAnswers(method, id)
            } else {
                attempts += 1
                if (attempts == 1) {
                    HermesServerFrame.Failure(
                        id = id,
                        error = buildJsonObject {
                            put("code", 5001)
                            put("message", "busy")
                        },
                    )
                } else {
                    catalogAnswer(id)
                }
            }
        }

        val firstTransport = FakeChatHostTransport().apply { this.answer = answer }
        val firstConfig = HermesSocketChatConfig(openTransport = { firstTransport }, timeoutMillis = 5_000)
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            firstConfig.read(profileHint = "personal", sessionId = "session-1")
        }
        firstTransport.ready(canonical = true)
        assertEquals("a busy model.options leaves the catalog empty", emptyList<Any>(), first.await().models)

        val secondTransport = FakeChatHostTransport().apply { this.answer = answer }
        val secondConfig = HermesSocketChatConfig(openTransport = { secondTransport }, timeoutMillis = 5_000)
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            secondConfig.read(profileHint = "personal", sessionId = "session-1")
        }
        secondTransport.ready(canonical = true)
        val snapshot = second.await()
        assertEquals("the next read fills the catalog", listOf("personal-go"), snapshot.models.map { it.id })
        assertEquals(setOf("omniroute"), snapshot.customProviders)
    }
}
