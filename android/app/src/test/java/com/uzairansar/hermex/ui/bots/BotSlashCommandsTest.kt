package com.uzairansar.hermex.ui.bots

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A bot connection's `commands.catalog` and its slash policy, ported from iOS
 * `BotSlashCommandTests` / `HermesSlashCommands.swift`.
 */
class BotSlashCommandsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text) as JsonObject

    private fun catalogReply(
        skills: String = """{"/work":{"origin":"user","usage":3},"/write-tests":{"origin":"bundled"}}""",
        pairs: String = """[["/model","Switch model"],["/work","Do focused work"],["/write-tests","Add tests"]]""",
        canon: String = """{"/model":"/model","/m":"/model"}""",
        commands: String = """{"/model":{"argument_mode":"options"}}""",
    ): JsonObject = json(
        """{"skills":$skills,"pairs":$pairs,"canon":$canon,"commands":$commands,
           "categories":[],"skill_count":2,"warning":"","future_field":{"nested":true}}""",
    )

    @Test
    fun `catalog reads skills with their descriptions and origin categories`() {
        val skills = BotSlashCatalog.skills(catalogReply())

        assertEquals(listOf("work", "write-tests"), skills.map { it.name })
        assertEquals("work", skills.first().slug)
        assertEquals("Do focused work", skills.first().description)
        assertEquals("user", skills.first().category)
        assertEquals("bundled", skills.last().category)
        assertEquals("Add tests", skills.last().description)
    }

    @Test
    fun `a skill shadowed by a host command or canon alias is never offered`() {
        val reply = catalogReply(
            skills = """{"/work":{},"/deploy":{},"/m":{}}""",
            pairs = """[["/deploy","exec: ./deploy.sh"]]""",
            canon = """{"/deploy":"/deploy","/m":"/model"}""",
            commands = "{}",
        )

        assertEquals(listOf("work"), BotSlashCatalog.skills(reply).map { it.name })
    }

    @Test
    fun `a missing or malformed reply yields no skills and no crash`() {
        assertTrue(BotSlashCatalog.skills(json("{}")).isEmpty())
        assertTrue(BotSlashCatalog.skills(json("""{"skills":"nope"}""")).isEmpty())

        val ragged = json(
            """{"skills":{"/work":null,"no-slash":{},"/two words":{},"/":{}},
                "pairs":["not a row",["/work"]]}""",
        )
        val skills = BotSlashCatalog.skills(ragged)
        assertEquals(listOf("work"), skills.map { it.name })
        assertNull(skills.first().description)
        assertNull(skills.first().category)
    }

    @Test
    fun `invocation reads the opening name and its argument`() {
        assertEquals(
            BotSlashInvocation("work", "fix the leak"),
            BotSlashCatalog.invocation("  /work fix the leak "),
        )
        assertEquals(BotSlashInvocation("work", ""), BotSlashCatalog.invocation("/work"))
        assertEquals(
            BotSlashInvocation("work", "fix it"),
            BotSlashCatalog.invocation("/work\nfix it"),
        )
        assertNull(BotSlashCatalog.invocation("/"))
        assertNull(BotSlashCatalog.invocation("hello /work"))
        assertNull(BotSlashCatalog.invocation(""))
    }

    @Test
    fun `a bot chat refuses commands that would start fork rename or rewind its one chat`() {
        val policy = HermesChatPolicy.forChat(canonicalHostSession = true)
        assertEquals(
            "A bot keeps one chat, so /new can’t start another.",
            policy.refusal("new"),
        )
        assertEquals(
            "A bot keeps one chat, so /reset can’t start another. Run /compress to free up its context.",
            policy.refusal("reset", canonicalName = "clear"),
        )
        assertEquals(
            "A bot keeps one chat, so /sessions can’t open another.",
            policy.refusal("sessions"),
        )
        assertEquals("A bot’s chat can’t be forked.", policy.refusal("fork"))
        assertEquals("A bot’s chat keeps the bot’s name.", policy.refusal("title"))
        assertEquals("A bot’s chat can’t be rewound.", policy.refusal("undo"))
        assertNull(policy.refusal("compress"))
        assertNull(policy.refusal("steer"))
    }

    @Test
    fun `a normal session allows every slash command`() {
        val policy = HermesChatPolicy.forChat(canonicalHostSession = false)
        assertEquals(HermesChatPolicy.Session, policy)
        assertNull(policy.refusal("new"))
        assertNull(policy.refusal("fork"))
        assertTrue(policy.offersHistoryActions)
        assertTrue(policy.picksProfile)
        assertEquals(true, HermesChatPolicy.BotChat.offersMentions)
    }

    @Test
    fun `a bot chat is detected by the host's title, not by the canonical wire alone`() {
        assertEquals(
            HermesChatPolicy.BotChat,
            com.uzairansar.hermex.ui.chat.ChatUiState(sessionTitle = "Bot Chat").chatPolicy,
        )
        assertEquals(
            HermesChatPolicy.BotChat,
            com.uzairansar.hermex.ui.chat.ChatUiState(sessionTitle = "Bot Chat · helper").chatPolicy,
        )
        assertEquals(
            HermesChatPolicy.Session,
            com.uzairansar.hermex.ui.chat.ChatUiState(sessionTitle = "Morning standup").chatPolicy,
        )
        assertEquals(
            HermesChatPolicy.Session,
            com.uzairansar.hermex.ui.chat.ChatUiState(isHostSessionCanonical = true).chatPolicy,
        )
    }
}
