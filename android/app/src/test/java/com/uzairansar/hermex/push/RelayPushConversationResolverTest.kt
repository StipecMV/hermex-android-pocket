package com.uzairansar.hermex.push

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Resolving a subagent's push to the conversation that delegated to it (iOS
 * `HermesSessionLookup.resolve`, `HermesSessionLookup.swift:77-119`).
 *
 * The rules this pins down: the child row is found by its exact stored key, a marked
 * `_delegate_from` wins over `parent_session_id`, a parent that ended in compression is
 * unproven and opens nothing, and a link with no Profile reads every Profile — only a key
 * exactly one of them has opens.
 */
class RelayPushConversationResolverTest {
    private class FakeSource(
        private val profiles: List<RelayPushProfile>,
        private val rows: Map<Pair<String, String>, RelayPushSessionRow>,
    ) : RelayPushSessionSource {
        val reads = mutableListOf<Pair<String, String>>()

        override suspend fun profiles(): List<RelayPushProfile> = profiles

        override suspend fun row(key: String, profile: String): RelayPushSessionRow? {
            reads += key to profile
            return rows[key to profile]
        }
    }

    private fun row(
        id: String,
        parentSessionId: String? = null,
        delegateFrom: String? = null,
        endReason: String? = null,
    ) = RelayPushSessionRow(id, parentSessionId, delegateFrom, endReason)

    private val defaultProfile = RelayPushProfile("default", isDefault = true)
    private val workProfile = RelayPushProfile("work")

    private fun resolver(source: RelayPushSessionSource) = RelayPushConversationResolver(source)

    private fun open(sessionId: String) = RelayPushOpenTarget.Session(sessionId)

    @Test
    fun aPushThatIsNotASubagentOpensTheChild() = runBlocking {
        val source = FakeSource(listOf(defaultProfile), mapOf(("child" to "default") to row("child")))

        assertEquals(open("child"), resolver(source).resolve("child", profile = "default", opensParent = false))
    }

    @Test
    fun aSubagentWithNoParentOpensItself() = runBlocking {
        val source = FakeSource(listOf(defaultProfile), mapOf(("child" to "default") to row("child")))

        assertEquals(open("child"), resolver(source).resolve("child", profile = "default", opensParent = true))
    }

    @Test
    fun aMarkedDelegatorWinsOverTheParentId() = runBlocking {
        // `_delegate_from` is stamped by `delegate_task`; `parent_session_id` may be a
        // compression segment, which would not name the delegator.
        val source = FakeSource(
            listOf(defaultProfile),
            mapOf(
                ("child" to "default") to row(
                    "child",
                    parentSessionId = "segment",
                    delegateFrom = "delegator",
                ),
                ("delegator" to "default") to row("delegator"),
            ),
        )

        assertEquals(open("delegator"), resolver(source).resolve("child", profile = "default", opensParent = true))
        assertEquals(listOf("child" to "default", "delegator" to "default"), source.reads)
    }

    @Test
    fun aParentThatDidNotCompressOpens() = runBlocking {
        val source = FakeSource(
            listOf(workProfile),
            mapOf(
                ("child" to "work") to row("child", parentSessionId = "parent"),
                ("parent" to "work") to row("parent", endReason = "turn_error"),
            ),
        )

        assertEquals(open("parent"), resolver(source).resolve("child", profile = "work", opensParent = true))
    }

    @Test
    fun aParentThatEndedInCompressionIsUnproven() = runBlocking {
        // It could be the subagent's own earlier segment or a delegator that compressed, so
        // the boundary is unproven and nothing opens (iOS `.gone`).
        val source = FakeSource(
            listOf(workProfile),
            mapOf(
                ("child" to "work") to row("child", parentSessionId = "segment"),
                ("segment" to "work") to row("segment", endReason = "compression"),
            ),
        )

        assertEquals(
            RelayPushOpenTarget.Unresolved,
            resolver(source).resolve("child", profile = "work", opensParent = true),
        )
    }

    @Test
    fun aNamedParentThatDoesNotExistOpensNothing() = runBlocking {
        val missingDelegator = FakeSource(
            listOf(defaultProfile),
            mapOf(("child" to "default") to row("child", delegateFrom = "gone")),
        )
        val missingParent = FakeSource(
            listOf(defaultProfile),
            mapOf(("child" to "default") to row("child", parentSessionId = "gone")),
        )

        assertEquals(
            RelayPushOpenTarget.Unresolved,
            resolver(missingDelegator).resolve("child", profile = "default", opensParent = true),
        )
        assertEquals(
            RelayPushOpenTarget.Unresolved,
            resolver(missingParent).resolve("child", profile = "default", opensParent = true),
        )
    }

    @Test
    fun aNamedProfileIsTheOnlyOneRead() = runBlocking {
        val source = FakeSource(
            listOf(defaultProfile, workProfile),
            mapOf(("child" to "work") to row("child")),
        )

        assertEquals(open("child"), resolver(source).resolve("child", profile = "work", opensParent = true))
        assertEquals(listOf("child" to "work"), source.reads)
    }

    @Test
    fun anEmptyProfileIsTheHostsDefault() = runBlocking {
        val source = FakeSource(
            listOf(workProfile, defaultProfile),
            mapOf(("child" to "default") to row("child")),
        )

        assertEquals(open("child"), resolver(source).resolve("child", profile = "", opensParent = true))
        assertEquals(listOf("child" to "default"), source.reads)
    }

    @Test
    fun withoutAProfileEveryProfileIsReadAndBothHitsAreAmbiguous() = runBlocking {
        // The same key under two Profiles cannot be told apart, so the link is unproven.
        val source = FakeSource(
            listOf(defaultProfile, workProfile),
            mapOf(
                ("child" to "default") to row("child"),
                ("child" to "work") to row("child"),
            ),
        )

        assertEquals(
            RelayPushOpenTarget.Unresolved,
            resolver(source).resolve("child", profile = null, opensParent = true),
        )
        assertEquals(2, source.reads.size)
    }

    @Test
    fun withoutAProfileExactlyOneHitOpens() = runBlocking {
        val source = FakeSource(
            listOf(defaultProfile, workProfile),
            mapOf(("child" to "work") to row("child", delegateFrom = "delegator")),
        )

        assertEquals(open("child"), resolver(source).resolve("child", profile = null, opensParent = false))
    }

    @Test
    fun anUnknownKeyOpensNothing() = runBlocking {
        val source = FakeSource(listOf(defaultProfile), emptyMap())

        assertEquals(
            RelayPushOpenTarget.Unresolved,
            resolver(source).resolve("child", profile = null, opensParent = true),
        )
    }

    @Test
    fun aRowTheHostPrefixedWithAnotherKeyIsNoMatch() = runBlocking {
        // The host answers an unknown key with the one session it prefixes.
        val source = FakeSource(
            listOf(defaultProfile),
            mapOf(("child" to "default") to row("child-other")),
        )

        assertEquals(
            RelayPushOpenTarget.Unresolved,
            resolver(source).resolve("child", profile = "default", opensParent = false),
        )
    }

    @Test
    fun aBlankLinkIsNeverRead() = runBlocking {
        val source = FakeSource(listOf(defaultProfile), emptyMap())

        assertEquals(RelayPushOpenTarget.Unresolved, resolver(source).resolve("   ", profile = null))
        assertTrue(source.reads.isEmpty())
    }

    @Test
    fun aHostListingNoProfilesOpensNothing() = runBlocking {
        val source = FakeSource(emptyList(), mapOf(("child" to "") to row("child")))

        assertEquals(
            RelayPushOpenTarget.Unresolved,
            resolver(source).resolve("child", profile = null, opensParent = false),
        )
    }

    @Test
    fun theDelegatorIsReadFromAnObjectOrAStringifiedModelConfig() {
        assertEquals(
            "delegator",
            relayPushDelegateFrom(buildJsonObject { put("_delegate_from", "delegator") }),
        )
        assertEquals("delegator", relayPushDelegateFrom(JsonPrimitive("{\"_delegate_from\": \"delegator\"}")))
    }

    @Test
    fun aMissingOrMalformedModelConfigNamesNoDelegator() {
        assertNull(relayPushDelegateFrom(null))
        assertNull(relayPushDelegateFrom(JsonPrimitive("not json")))
        assertNull(relayPushDelegateFrom(buildJsonObject { put("model", "x") }))
        assertNull(relayPushDelegateFrom(buildJsonObject { put("_delegate_from", "  ") }))
    }
}
