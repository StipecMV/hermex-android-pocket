package com.uzairansar.hermex.ui.screen

import com.uzairansar.hermex.data.screen.ScreenSession
import com.uzairansar.hermex.data.screen.ScreenSource

/**
 * One state with no picture: what happened and what can be done. The title and message are
 * catalogue keys; [detail], [command] and [hostWords] are the host's own words and are shown
 * verbatim, as iOS's `ScreenNotice` does (`ScreenView.swift:438-460`).
 *
 * Pure data, so the mapping from the session's sixteen phases to the copy a user reads is a JVM
 * test rather than a rendered screen.
 */
internal data class ScreenNoticeState(
    val title: String,
    val message: String? = null,
    val detail: String? = null,
    /** A command to run on the host, copied from here rather than typed by hand. */
    val command: String? = null,
    /** The privacy switches this host is missing, each a catalogue key. */
    val permissions: List<String> = emptyList(),
    /** The line under the command, for a state that asks the user to read the host's output. */
    val footnote: String? = null,
    /** Whether a retry can change anything: "Check Again", which re-reads the host. */
    val canCheckAgain: Boolean = false,
    /**
     * Whether a takeover nobody will end can be cleared from this state: iOS's `staleTakeover`
     * (`ScreenView.swift:345-356`), shown only where control can be read without a stream.
     */
    val allowsForceHandBack: Boolean = false,
)

/**
 * What `phase` shows when there is no picture to draw; null while a picture is (or is about to be)
 * on screen. Port of the `switch session.phase` in iOS `ScreenView.content` (`:115-214`).
 *
 * The actions iOS offers here that start, install or restart something are the next slice's, so a
 * state whose only way forward is one of them says so and offers no button this build cannot
 * honour.
 */
internal fun screenNoticeFor(phase: ScreenSession.Phase): ScreenNoticeState? = when (phase) {
    ScreenSession.Phase.Connecting -> ScreenNoticeState(title = "Connecting")
    ScreenSession.Phase.Live, ScreenSession.Phase.Reconnecting -> null
    ScreenSession.Phase.Stopped -> ScreenNoticeState(
        title = "Screen is off",
        message = "Starting it uses about 1.5 GB of memory on the host. It stops after 30 minutes unused.",
        // iOS's Start Screen is S5; reading the host again still helps after one starts elsewhere.
        canCheckAgain = true,
    )
    ScreenSession.Phase.Starting -> ScreenNoticeState(
        title = "Starting the screen",
        message = "This takes a few seconds. You can leave and come back.",
    )
    is ScreenSession.Phase.Blocked -> ScreenNoticeState(
        title = "This screen can't start",
        detail = phase.reason,
        canCheckAgain = true,
    )
    is ScreenSession.Phase.NeedsPackages -> ScreenNoticeState(
        title = "Install the desktop on this host",
        message = if (phase.command == null) {
            "This Linux host needs a few packages, and has no package manager Hermes knows."
        } else {
            "This Linux host needs a few packages. Run this on the host:"
        },
        command = phase.command,
        canCheckAgain = true,
    )
    ScreenSession.Phase.Unavailable -> ScreenNoticeState(
        title = "No screen on this host",
        message = "This Hermes release doesn't offer a bot desktop.",
    )
    ScreenSession.Phase.PluginNotInstalled -> ScreenNoticeState(
        title = "Show this computer's desktop?",
        message = "Hermex installs the hermex-screen plugin on this host. Anyone with this server's login can then see and control everything on this computer.",
        // Installing the plugin is the next slice's; reading again still helps after one installs
        // it elsewhere.
        canCheckAgain = true,
        allowsForceHandBack = true,
    )
    ScreenSession.Phase.PluginBusy -> ScreenNoticeState(
        title = "Setting up this host",
        message = "This can take a moment. You can leave and come back.",
    )
    is ScreenSession.Phase.PluginNeedsRestart -> ScreenNoticeState(
        title = "Restart Hermes to finish",
        // A host without hermex-push has no restart route yet in this build (iOS reads
        // `servesWebapp`, `ScreenSession.swift:624-628`), so the dashboard's own restart is named.
        message = "The plugin is installed. Restart the dashboard on the host, then check again.",
        canCheckAgain = true,
        allowsForceHandBack = true,
    )
    ScreenSession.Phase.PluginFailed -> ScreenNoticeState(
        title = "The plugin didn't load",
        message = "Hermes couldn't load hermex-screen, and restarting won't fix it. The dashboard log on the host says why.",
        canCheckAgain = true,
        allowsForceHandBack = true,
    )
    is ScreenSession.Phase.HostRefused -> ScreenNoticeState(
        title = "This host can't show its screen",
        detail = phase.message,
        canCheckAgain = true,
        allowsForceHandBack = true,
    )
    is ScreenSession.Phase.DriverProblem -> ScreenNoticeState(
        title = "The computer-use driver isn't ready",
        detail = phase.message,
        command = "hermes computer-use doctor",
        footnote = "Run this on the host to see what's wrong.",
        canCheckAgain = true,
        allowsForceHandBack = true,
    )
    is ScreenSession.Phase.PermissionsMissing -> ScreenNoticeState(
        title = "Allow screen access",
        message = "On this computer, in its privacy settings, turn on CuaDriver under:",
        permissions = buildList {
            if (phase.accessibility) add("Accessibility")
            if (phase.screenRecording) add("Screen Recording")
        },
        canCheckAgain = true,
        allowsForceHandBack = true,
    )
    ScreenSession.Phase.Failed -> ScreenNoticeState(
        title = "Couldn't show the screen",
        message = "The connection to the screen was refused or broke.",
        canCheckAgain = true,
    )
}

/** The pill over a live picture: whose control it is, or that it is coming back. */
internal fun screenStatusLabel(phase: ScreenSession.Phase, control: ScreenSession.Control): String = when {
    phase == ScreenSession.Phase.Reconnecting -> "Reconnecting"
    control == ScreenSession.Control.Mine -> "You have control"
    control == ScreenSession.Control.Other -> "Another session holds control"
    else -> "Bot in control"
}

/** One line under the picture for a notice the state alone doesn't explain (`ScreenView.swift:374-386`). */
internal fun screenNoticeLine(notice: ScreenSession.Notice?): String? = when (notice) {
    ScreenSession.Notice.SomeoneTookOver -> "Someone else took over. You're watching now."
    ScreenSession.Notice.HandedBackAutomatically -> "Control went back to the bot after 15 minutes."
    ScreenSession.Notice.ReturnedToBot -> "Control went back to the bot."
    ScreenSession.Notice.TakeOverFailed -> "Couldn't take over. Check the connection and try again."
    ScreenSession.Notice.HandBackFailed -> "Couldn't hand back, so the bot stays paused. You can try again from Bots."
    ScreenSession.Notice.ForceFailed -> "Couldn't hand back. Check the connection and try again."
    ScreenSession.Notice.StopFailed -> "Couldn't stop the screen. Check the connection and try again."
    ScreenSession.Notice.PluginActionFailed -> "That didn't work on the host. Check the connection and try again."
    null -> null
}

/** The header's second line: what kind of desktop is on screen (`ScreenView.swift:79-92`). */
internal fun screenSubtitle(source: ScreenSource): String = when (source) {
    ScreenSource.BotDesktop -> "Bot desktop"
    ScreenSource.HostDesktop -> "This computer's real desktop"
}
