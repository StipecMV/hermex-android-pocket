package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.data.preferences.ModelFavoriteKey
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #612: `model.options` carries `providers[].capabilities[modelId]` (iOS
 * `HermesModelCatalog.init`). Android did not parse them at all, so the composer showed Fast and
 * Reasoning pills for models whose capabilities said `false`. Parsing is tolerant: a missing flag,
 * a non-boolean value or a malformed object stays null (allowed, as iOS `flag != false`).
 */
class HermesComposerCapabilitiesTest {

    @Test
    fun modelOptionsCapabilitiesAreParsedPerProviderAndModelTolerantly() = runTest {
        val transport = FakeChatHostTransport()
        transport.answer = { method, id ->
            when (method) {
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
                HermesMethod.ModelOptions -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put("model", "gpt-5")
                        put("provider", "openai")
                        put(
                            "providers",
                            JsonArray(
                                listOf(
                                    buildJsonObject {
                                        put("slug", "openai")
                                        put("authenticated", true)
                                        put(
                                            "models",
                                            JsonArray(
                                                listOf(
                                                    JsonPrimitive("gpt-5"),
                                                    JsonPrimitive("gpt-4"),
                                                    JsonPrimitive("gpt-nested"),
                                                    JsonPrimitive("gpt-no-flags"),
                                                    JsonPrimitive("gpt-cut"),
                                                ),
                                            ),
                                        )
                                        put(
                                            "capabilities",
                                            buildJsonObject {
                                                put(
                                                    "gpt-5",
                                                    buildJsonObject {
                                                        put("fast", true)
                                                        put("reasoning", true)
                                                    },
                                                )
                                                put(
                                                    "gpt-4",
                                                    buildJsonObject {
                                                        put("fast", false)
                                                        put("reasoning", false)
                                                    },
                                                )
                                                // A newer host may nest the flag or send a string; both read tolerantly.
                                                put(
                                                    "gpt-nested",
                                                    buildJsonObject {
                                                        put("fast", "true")
                                                        put("reasoning", buildJsonObject { put("flag", false) })
                                                    },
                                                )
                                                // `gpt-no-flags` has no entry at all: unknown = allowed.
                                                // `gpt-cut` is not in `unavailable_models` but is absent from the reply.
                                            },
                                        )
                                        put("unavailable_models", JsonArray(listOf(JsonPrimitive("gpt-cut"))))
                                    },
                                    buildJsonObject {
                                        // An unauthenticated provider is not part of the catalog.
                                        put("slug", "closed")
                                        put("authenticated", false)
                                        put("models", JsonArray(listOf(JsonPrimitive("secret"))))
                                        put(
                                            "capabilities",
                                            buildJsonObject {
                                                put("secret", buildJsonObject { put("fast", true) })
                                            },
                                        )
                                    },
                                ),
                            ),
                        )
                    },
                )
                else -> null
            }
        }
        val config = HermesSocketChatConfig(openTransport = { transport })
        val read = async(start = CoroutineStart.UNDISPATCHED) {
            config.read(profileHint = "personal", sessionId = "session-1")
        }
        assertTrue("the config socket opened", transport.listeners.isNotEmpty())
        transport.ready(canonical = true)
        val snapshot = read.await()

        assertEquals(
            listOf("gpt-5", "gpt-4", "gpt-nested", "gpt-no-flags"),
            snapshot.models.map { it.id },
        )
        assertTrue(snapshot.models.all { it.provider == "openai" })

        assertEquals(
            ModelCapabilities(fast = true, reasoning = true),
            snapshot.capabilities[ModelFavoriteKey("gpt-5", "openai")],
        )
        assertEquals(
            ModelCapabilities(fast = false, reasoning = false),
            snapshot.capabilities[ModelFavoriteKey("gpt-4", "openai")],
        )
        assertEquals(
            ModelCapabilities(fast = true, reasoning = false),
            snapshot.capabilities[ModelFavoriteKey("gpt-nested", "openai")],
        )
        assertNull(
            "an absent capability entry leaves the model unknown (allowed)",
            snapshot.capabilities[ModelFavoriteKey("gpt-no-flags", "openai")],
        )
        assertFalse(
            "an unavailable model is not in the catalog or its capabilities",
            snapshot.capabilities.containsKey(ModelFavoriteKey("gpt-cut", "openai")),
        )
        assertFalse(
            "an unauthenticated provider is skipped",
            snapshot.models.any { it.id == "secret" },
        )
    }

    @Test
    fun userDefinedProvidersAreReportedAsCustomProviders() = runTest {
        // #669: Saved Custom lists the Profile's own provider combos (OmniRoute), so the catalog
        // read has to say which providers are user-defined (`model.options.providers[].is_user_defined`).
        val transport = FakeChatHostTransport()
        transport.answer = { method, id ->
            when (method) {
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
                HermesMethod.ModelOptions -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put("model", "personal-go")
                        put("provider", "omniroute")
                        put(
                            "providers",
                            JsonArray(
                                listOf(
                                    buildJsonObject {
                                        put("slug", "opencode-go")
                                        put("authenticated", true)
                                        put("is_user_defined", false)
                                        put("models", JsonArray(listOf(JsonPrimitive("deepseek-v4.1-flash"))))
                                    },
                                    buildJsonObject {
                                        put("slug", "omniroute")
                                        put("authenticated", true)
                                        put("is_user_defined", true)
                                        put(
                                            "models",
                                            JsonArray(
                                                listOf(
                                                    JsonPrimitive("personal-go"),
                                                    JsonPrimitive("memory-stable"),
                                                ),
                                            ),
                                        )
                                    },
                                ),
                            ),
                        )
                    },
                )
                else -> null
            }
        }
        val config = HermesSocketChatConfig(openTransport = { transport })
        val read = async(start = CoroutineStart.UNDISPATCHED) {
            config.read(profileHint = "personal", sessionId = "session-1")
        }
        assertTrue("the config socket opened", transport.listeners.isNotEmpty())
        transport.ready(canonical = true)
        val snapshot = read.await()

        assertEquals(setOf("omniroute"), snapshot.customProviders)
        assertTrue("a catalog provider is not a custom provider", "opencode-go" !in snapshot.customProviders)
    }
}
