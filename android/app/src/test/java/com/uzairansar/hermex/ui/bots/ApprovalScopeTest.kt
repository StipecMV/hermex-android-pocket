package com.uzairansar.hermex.ui.bots

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The one line an approval card shows above its buttons (iOS `ApprovalScope`,
 * `Models/Approval.swift:158-325`). Only the bot chat's host is modelled: Session means this
 * chat and Always writes the Profile's allowlist, so a Tirith finding stays session-only.
 *
 * Every expectation here is the iOS sentence with the host's own text in it — a raw pattern
 * key never reaches the screen.
 */
class ApprovalScopeTest {
    private fun approval(text: String) =
        BotApprovalRequest.fromJson(Json.parseToJsonElement(text))

    private fun line(keys: List<String>, description: String? = null, command: String? = null, toolName: String? = null) =
        ApprovalScope.line(
            keys = keys,
            description = description,
            command = command,
            toolName = toolName,
            offersSession = true,
            offersAlways = true,
        )

    /** A shell key is the host's own danger description, so it is quoted as sent. */
    @Test
    fun aShellKeyIsQuotedInBothChoices() {
        val scope = line(keys = listOf("rm -rf build"), description = "recursive delete; rm -rf build")

        assertEquals(
            "Allow session covers every “%@” in this chat; Always allow covers it for this Profile from now on.",
            scope?.template,
        )
        assertEquals(listOf("rm -rf build"), scope?.arguments)
    }

    /** The default plugin rule key names its tool; a custom one falls back to `tool_name`. */
    @Test
    fun aPluginRuleNamesItsToolRatherThanItsKey() {
        assertEquals(
            listOf("mcp__files__write"),
            line(keys = listOf("plugin_rule:mcp__files__write:0123456789ab"))?.arguments,
        )
        assertEquals(
            listOf("mcp__files__write"),
            line(keys = listOf("plugin_rule:custom rule"), toolName = " mcp__files__write ")?.arguments,
        )
        // No rule-shaped tool and no tool_name: the `<tool>` the command shows.
        assertEquals(
            listOf("Bash"),
            line(keys = listOf("plugin_rule:custom rule"), command = "<Bash> ls -la")?.arguments,
        )
        // A rule key is never the label.
        assertEquals(
            "Allow session covers every action like this one in this chat; Always allow covers it for this Profile from now on.",
            line(keys = listOf("plugin_rule:custom rule"))?.template,
        )
    }

    @Test
    fun pythonAndSshShapesHaveTheirOwnSentences() {
        assertEquals(
            "Allow session covers every Python script in this chat; Always allow covers every Python script for this Profile from now on.",
            line(keys = listOf("execute_code"))?.template,
        )
        assertEquals(
            "Allow session covers writes to SSH config in this chat; Always allow covers them for this Profile from now on.",
            line(keys = listOf("ssh_config_write"))?.template,
        )
    }

    @Test
    fun computerUseNamesTheActionAndMode() {
        val scope = line(keys = listOf("cua:click:guarded"))

        assertEquals(
            "Allow session covers computer use: %@ (%@) in this chat; Always allow covers it for this Profile from now on.",
            scope?.template,
        )
        assertEquals(listOf("click", "guarded"), scope?.arguments)
        // Not the shape: the whole key must match, so a longer one is not read as computer use.
        assertEquals(
            "Allow session covers every action like this one in this chat; Always allow covers it for this Profile from now on.",
            line(keys = listOf("cua:click:guarded:extra"))?.template,
        )
    }

    /** Hermes keeps a finding session-only under Always too, so it gets the chat sentence. */
    @Test
    fun aSecurityFindingStaysSessionOnly() {
        assertEquals(
            "Allow session covers this security finding in this chat.",
            line(keys = listOf("tirith:curly_quotes"))?.template,
        )
        assertEquals(
            "Allow session covers this security finding in this chat.",
            ApprovalScope.line(
                keys = listOf("tirith:curly_quotes"),
                description = null,
                command = null,
                toolName = null,
                offersSession = true,
                offersAlways = false,
            )?.template,
        )
    }

    @Test
    fun aShellKeyBesideAFindingSaysTheFindingIsNotPermanent() {
        val scope = line(
            keys = listOf("tirith:curly_quotes", "rm -rf build"),
            description = "rm -rf build",
        )

        assertEquals(
            "Allow session covers “%@” and this security finding in this chat; Always allow covers “%@” for this Profile from now on. The security finding stays allowed for this chat only.",
            scope?.template,
        )
        assertEquals(listOf("rm -rf build", "rm -rf build"), scope?.arguments)
    }

    /** Allow session but no Always: at the pin, only a finding is all Tirith. */
    @Test
    fun withoutAlwaysTheLinePromisesOnlyThisChat() {
        val scope = ApprovalScope.line(
            keys = listOf("rm -rf build"),
            description = "rm -rf build",
            command = null,
            toolName = null,
            offersSession = true,
            offersAlways = false,
        )

        assertEquals("Allow session covers every action like this one in this chat.", scope?.template)
        assertEquals(emptyList<String>(), scope?.arguments)
    }

    /** Nil when Allow session isn't offered, no key was sent, or the prompt saves nothing. */
    @Test
    fun noLineWhenThereIsNoScopeToDescribe() {
        assertNull(
            ApprovalScope.line(
                keys = listOf("rm -rf build"),
                description = null,
                command = null,
                toolName = null,
                offersSession = false,
                offersAlways = false,
            ),
        )
        assertNull(line(keys = emptyList()))
        assertNull(line(keys = listOf("mcp_elicitation")))
        assertNull(line(keys = listOf("protected_instruction_file")))
        // A one-time key beside a real one still saves nothing at all.
        assertNull(line(keys = listOf("mcp_elicitation", "rm -rf build")))
    }

    /**
     * The approval model derives the line from what the host sent; the card localizes the
     * template with the host's own text.
     */
    @Test
    fun anApprovalDerivesItsScopeFromTheHostsPayload() {
        val approval = approval(
            """{"request_id":"req-1","command":"rm -rf build","description":"rm -rf build",
               "cwd":"/Users/dev/project","pattern_keys":["rm -rf build"],
               "choices":["once","session","always","deny"]}""",
        )

        val scope = approval?.scopeLine
        assertEquals(
            "Allow session covers every “%@” in this chat; Always allow covers it for this Profile from now on.",
            scope?.template,
        )
        assertEquals(listOf("rm -rf build"), scope?.arguments)
        assertEquals("/Users/dev/project", approval?.workingDirectory)
    }

    /** The chat's webui approval card says "this session"/"on this server", not this chat. */
    @Test
    fun aWebuiShellKeyNamesThisSessionAndTheServer() {
        val scope = ApprovalScope.line(
            keys = listOf("rm -rf build"),
            description = "rm -rf build",
            command = "rm -rf build",
            toolName = null,
            host = ApprovalScope.Host.Webui,
        )
        assertEquals(
            "Allow session covers every “%@” in this session; Always allow covers it on this server from now on.",
            scope?.template,
        )
        assertEquals(listOf("rm -rf build"), scope?.arguments)
    }

    @Test
    fun aWebuiSecurityFindingHasItsOwnServerSentence() {
        assertEquals(
            "Allow session covers this security finding in this session; Always allow covers it on this server from now on.",
            ApprovalScope.line(
                keys = listOf("tirith:curly_quotes"),
                description = null,
                command = null,
                toolName = null,
                host = ApprovalScope.Host.Webui,
            )?.template,
        )
        val both = ApprovalScope.line(
            keys = listOf("tirith:curly_quotes", "rm -rf build"),
            description = "rm -rf build",
            command = null,
            toolName = null,
            host = ApprovalScope.Host.Webui,
        )
        assertEquals(
            "Allow session covers “%@” and this security finding in this session; Always allow covers both on this server from now on.",
            both?.template,
        )
        assertEquals(listOf("rm -rf build"), both?.arguments)
    }

    @Test
    fun webuiDescribesEachShapeWithTheServerNouns() {
        fun webui(keys: List<String>, description: String? = null, command: String? = null, toolName: String? = null) =
            ApprovalScope.line(keys, description, command, toolName, ApprovalScope.Host.Webui)

        assertEquals(
            "Allow session covers every %@ call for this reason in this session; Always allow covers it on this server from now on.",
            webui(listOf("plugin_rule:mcp__files__write:0123456789ab"))?.template,
        )
        assertEquals(listOf("mcp__files__write"), webui(listOf("plugin_rule:mcp__files__write:0123456789ab"))?.arguments)
        assertEquals(
            "Allow session covers every Python script in this session; Always allow covers every Python script on this server from now on.",
            webui(listOf("execute_code"))?.template,
        )
        assertEquals(
            "Allow session covers writes to SSH config in this session; Always allow covers them on this server from now on.",
            webui(listOf("ssh_config_write"))?.template,
        )
        val computer = webui(listOf("cua:click:guarded"))
        assertEquals(
            "Allow session covers computer use: %@ (%@) in this session; Always allow covers it on this server from now on.",
            computer?.template,
        )
        assertEquals(listOf("click", "guarded"), computer?.arguments)
        assertEquals(
            "Allow session covers every action like this one in this session; Always allow covers it on this server from now on.",
            webui(listOf("something-else"))?.template,
        )
        assertNull(webui(emptyList()))
        assertNull(webui(listOf("mcp_elicitation")))
    }

    /** A smart-denied prompt offers once and deny: nothing to describe. */
    @Test
    fun aSmartDeniedApprovalHasNoScopeLine() {
        val approval = approval(
            """{"request_id":"req-1","command":"rm -rf build","pattern_keys":["rm -rf build"],
               "choices":["once","deny"]}""",
        )

        assertEquals(listOf(BotApprovalRequest.Choice.Once, BotApprovalRequest.Choice.Deny), approval?.choices)
        assertNull(approval?.scopeLine)
        // The rebuilt smart-denied shape is the same two choices, so the same silence.
        assertNull(
            approval("""{"request_id":"req-2","pattern_keys":["rm -rf build"],"smart_denied":true}""")?.scopeLine,
        )
    }
}
