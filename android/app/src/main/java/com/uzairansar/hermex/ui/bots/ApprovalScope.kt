package com.uzairansar.hermex.ui.bots

/**
 * The one line an approval card shows above its buttons, saying what Allow session and
 * Always allow will cover (iOS `ApprovalScope`, `Models/Approval.swift:158-325`).
 *
 * A raw pattern key never reaches the screen. A shell key is the host's own danger
 * description (`detect_dangerous_command` returns it as the key), so it is quoted as sent;
 * the other shapes hermes-agent `ca678285` writes get a plain label, and anything else is
 * "every action like this one". Each case is one whole-sentence catalog string, so only host
 * text is interpolated.
 *
 * The bot chat is iOS's `.hermes` host: Session means this chat, Always writes the
 * Profile's `command_allowlist` and downgrades Tirith findings to the session. The chat
 * approval card's webui prompt is iOS's `.webui` host: both choices are always offered and
 * Always persists every key on the server.
 */
object ApprovalScope {
    /** Whose allowlist the choices write, which fixes the nouns and whether Always keeps a
     *  security finding session-only (iOS `ApprovalScope.Host`, `Models/Approval.swift:171-181`). */
    sealed interface Host {
        /** Bot Chat on Hermes. Only the choices the host offered are described. */
        data class Hermes(val offersSession: Boolean, val offersAlways: Boolean) : Host

        /** The chat's webui prompt, which always offers both choices. */
        data object Webui : Host
    }
    /**
     * One catalogue sentence and the host text it interpolates, in the order the catalogue
     * placeholders read them. The card localizes it at render time (`localizedStringFormat`),
     * which is where Android resolves copy.
     */
    data class Line(val template: String, val arguments: List<String> = emptyList())

    /** What one set of keys allowlists, in the terms the line can name. */
    private sealed interface Subject {
        data class Shell(val label: String) : Subject
        data class PluginTool(val tool: String) : Subject
        data object PythonScript : Subject
        data object SshConfig : Subject
        data class ComputerUse(val action: String, val mode: String) : Subject
        data object SecurityFinding : Subject
        data class ShellAndSecurityFinding(val label: String) : Subject
        data object Other : Subject
    }

    /**
     * Keys whose prompts grant every allow choice for one call only and save nothing: MCP
     * trust and elicitation consent (`_consent` in `tools/approval_prompt.py`) and protected
     * instruction file writes (`tools/file_tools_write_guards.py`).
     */
    private val ONE_TIME_KEYS = setOf("mcp_elicitation", "protected_instruction_file")

    private val COMPUTER_USE = Regex("cua:([^:]+):([^:]+)")
    private val PLUGIN_RULE_TOOL = Regex("(.+):[0-9a-f]{12}")
    private val COMMAND_TOOL = Regex("^<([^<>\\s]+)>")

    /**
     * Null when Allow session isn't offered (a smart-denied prompt, or a room approval's once
     * and deny), the host sent no keys to allowlist, or the prompt is a one-time confirmation
     * with no scope to describe.
     */
    fun line(
        keys: List<String>,
        description: String?,
        command: String?,
        toolName: String?,
        host: Host,
    ): Line? {
        if (keys.isEmpty() || keys.any(ONE_TIME_KEYS::contains)) return null
        val subject = subject(keys, description, command, toolName)
        return when (host) {
            Host.Webui -> serverSentence(subject)
            is Host.Hermes -> {
                if (!host.offersSession) return null
                if (host.offersAlways) profileSentence(subject) else chatSentence(subject)
            }
        }
    }

    /** Hermes with the offered choices, kept for the bot chat's call sites. */
    fun line(
        keys: List<String>,
        description: String?,
        command: String?,
        toolName: String?,
        offersSession: Boolean,
        offersAlways: Boolean,
    ): Line? = line(
        keys = keys,
        description = description,
        command = command,
        toolName = toolName,
        host = Host.Hermes(offersSession = offersSession, offersAlways = offersAlways),
    )

    /**
     * A command prompt carries at most one Tirith finding and one shell key
     * (`check_all_command_guards`); every other gate sends a single key.
     */
    private fun subject(
        keys: List<String>,
        description: String?,
        command: String?,
        toolName: String?,
    ): Subject {
        val findings = keys.filter { it.startsWith("tirith:") }
        val others = keys.filterNot { it.startsWith("tirith:") }
        return when {
            findings.size == 1 && others.isEmpty() -> Subject.SecurityFinding
            findings.isEmpty() && others.size == 1 ->
                subject(others.single(), description, command, toolName)

            findings.size == 1 && others.size == 1 -> {
                val shell = subject(others.single(), description, null, null)
                if (shell is Subject.Shell) Subject.ShellAndSecurityFinding(shell.label) else Subject.Other
            }

            else -> Subject.Other
        }
    }

    private fun subject(
        key: String,
        description: String?,
        command: String?,
        toolName: String?,
    ): Subject {
        if (key == "execute_code") return Subject.PythonScript
        if (key == "ssh_config_write") return Subject.SshConfig
        if (key.startsWith("plugin_rule:")) {
            val rule = key.removePrefix("plugin_rule:")
            return pluginTool(rule, command, toolName)?.let(Subject::PluginTool) ?: Subject.Other
        }
        COMPUTER_USE.matchEntire(key)?.let { match ->
            return Subject.ComputerUse(match.groupValues[1], match.groupValues[2])
        }
        // A shell key is one `; `-joined part of the description. Checked last: the
        // `execute_code` description also mentions its key.
        val parts = description?.split("; ")?.map(String::trim)
        return if (parts?.contains(key) == true) Subject.Shell(key) else Subject.Other
    }

    /**
     * The tool from the default `<tool>:<sha12>` rule key, else the host's `tool_name`, else
     * the `<tool>` the command shows. A custom rule key names no tool, and the rule key itself
     * is never a label.
     */
    private fun pluginTool(rule: String, command: String?, toolName: String?): String? {
        PLUGIN_RULE_TOOL.matchEntire(rule)?.let { return it.groupValues[1] }
        toolName?.trim()?.takeIf(String::isNotEmpty)?.let { return it }
        return command?.let { COMMAND_TOOL.find(it)?.groupValues?.get(1) }
    }

    /** Hermes with both choices offered. */
    private fun profileSentence(subject: Subject): Line = when (subject) {
        is Subject.Shell -> Line(
            "Allow session covers every “%@” in this chat; Always allow covers it for this Profile from now on.",
            listOf(subject.label),
        )

        is Subject.PluginTool -> Line(
            "Allow session covers every %@ call for this reason in this chat; Always allow covers it for this Profile from now on.",
            listOf(subject.tool),
        )

        Subject.PythonScript -> Line(
            "Allow session covers every Python script in this chat; Always allow covers every Python script for this Profile from now on.",
        )

        Subject.SshConfig -> Line(
            "Allow session covers writes to SSH config in this chat; Always allow covers them for this Profile from now on.",
        )

        is Subject.ComputerUse -> Line(
            "Allow session covers computer use: %@ (%@) in this chat; Always allow covers it for this Profile from now on.",
            listOf(subject.action, subject.mode),
        )

        // Hermes keeps a finding session-only under Always too.
        Subject.SecurityFinding -> chatSentence(subject)

        is Subject.ShellAndSecurityFinding -> Line(
            "Allow session covers “%@” and this security finding in this chat; Always allow covers “%@” for this Profile from now on. The security finding stays allowed for this chat only.",
            listOf(subject.label, subject.label),
        )

        Subject.Other -> Line(
            "Allow session covers every action like this one in this chat; Always allow covers it for this Profile from now on.",
        )
    }

    /**
     * Hermes with Allow session but no Always: at the pin, only a prompt whose keys are all
     * Tirith findings (`permanent_capable` is false).
     */
    private fun chatSentence(subject: Subject): Line = if (subject == Subject.SecurityFinding) {
        Line("Allow session covers this security finding in this chat.")
    } else {
        Line("Allow session covers every action like this one in this chat.")
    }

    /** webui, where both choices are always offered and Always persists every key. */
    private fun serverSentence(subject: Subject): Line = when (subject) {
        is Subject.Shell -> Line(
            "Allow session covers every “%@” in this session; Always allow covers it on this server from now on.",
            listOf(subject.label),
        )

        is Subject.PluginTool -> Line(
            "Allow session covers every %@ call for this reason in this session; Always allow covers it on this server from now on.",
            listOf(subject.tool),
        )

        Subject.PythonScript -> Line(
            "Allow session covers every Python script in this session; Always allow covers every Python script on this server from now on.",
        )

        Subject.SshConfig -> Line(
            "Allow session covers writes to SSH config in this session; Always allow covers them on this server from now on.",
        )

        is Subject.ComputerUse -> Line(
            "Allow session covers computer use: %@ (%@) in this session; Always allow covers it on this server from now on.",
            listOf(subject.action, subject.mode),
        )

        Subject.SecurityFinding -> Line(
            "Allow session covers this security finding in this session; Always allow covers it on this server from now on.",
        )

        is Subject.ShellAndSecurityFinding -> Line(
            "Allow session covers “%@” and this security finding in this session; Always allow covers both on this server from now on.",
            listOf(subject.label),
        )

        Subject.Other -> Line(
            "Allow session covers every action like this one in this session; Always allow covers it on this server from now on.",
        )
    }
}
