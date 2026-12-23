package com.uzairansar.hermex.transport

/**
 * Canonical Hermes host method names.
 *
 * Mirrors `HermesCall.method` in Hermex iOS 2.2.0
 * (`HermesMobile/Networking/Hermes/HermesCall.swift`). Only the chat-critical subset is
 * listed so far; add names as the transport grows, never invent one.
 */
object HermesMethod {
    const val GatewayPing = "gateway.ping"
    const val ClientCapabilities = "client.capabilities"

    const val ProfilesList = "profiles.list"
    const val ProfilesDescribe = "profiles.describe"
    /** iOS `HermesCall.profilesCreate`: a new bot, cloned from a source or from scratch (#566). */
    const val ProfilesCreate = "profiles.create"
    /** iOS `HermesCall.profilesGetAsset`: the one asset Hermex reads (`HermesCall.swift:650`). */
    const val ProfilesGetAsset = "profiles.get_asset"
    /** iOS `HermesCall.profilesConfigure`: the one persona write (description, soul, look). */
    const val ProfilesConfigure = "profiles.configure"
    /** iOS `HermesCall.profilesSetAsset`: the avatar photo asset (`HermesCall.swift:651-654`). */
    const val ProfilesSetAsset = "profiles.set_asset"

    const val SessionList = "session.list"
    const val SessionCreate = "session.create"
    const val SessionResume = "session.resume"
    const val SessionEventsSince = "session.events.since"
    const val SessionDetach = "session.detach"
    const val SessionActiveList = "session.active_list"
    const val SessionMostRecent = "session.most_recent"
    /** iOS `HermesCall.setupStatus` (#1893): whether a Profile has a working model provider. */
    const val SetupStatus = "setup.status"
    const val SessionTitle = "session.title"
    const val SessionClose = "session.close"
    const val SessionDelete = "session.delete"
    const val SessionBranch = "session.branch"
    const val SessionMutate = "session.mutate"
    const val SessionUndo = "session.undo"
    const val SessionCompress = "session.compress"
    const val SessionInterrupt = "session.interrupt"
    const val SessionSteer = "session.steer"
    const val SessionRedirect = "session.redirect"
    const val SessionCwdSet = "session.cwd.set"
    /** iOS `HermesCall.sessionWorkspaceMove`: Move to Project / Move to Hermes (`122adb7a`). */
    const val SessionWorkspaceMove = "session.workspace.move"

    /**
     * A Profile's project lanes (iOS `HermesCall.projectsTree`, `HermesCall.swift:176,695`):
     * `{profile}` in, `{projects, ...}` out, each node carrying its primary host folder. The
     * lane a session belongs to is read, never written — the host derives it from folders.
     */
    const val ProjectsTree = "projects.tree"

    /**
     * `/rollback` in a Hermes chat (iOS `HermesCall.rollback*`, `HermesCall.swift:176`, #1728):
     * the runtime's file checkpoints in `{session_id}` out `{enabled, checkpoints}`, a named
     * checkpoint's `{stat, diff}` by hash, and a restore by hash — sent once, never the number.
     */
    const val RollbackList = "rollback.list"
    const val RollbackDiff = "rollback.diff"
    const val RollbackRestore = "rollback.restore"

    const val SessionControl = "session.control"
    const val SessionControlRead = "session.control.read"
    /** iOS `HermesCall.sessionContextBreakdown` (#1933): what fills a chat's context window. */
    const val SessionContextBreakdown = "session.context_breakdown"

    /**
     * Delegated workers of one Hermes chat (iOS `HermesCall.subagentList` / `subagentTail` /
     * `subagentInterrupt`, `HermesCall.swift:295-297`): the live roster, one worker's opt-in
     * output tail, and the destructive stop of one worker.
     */
    const val SubagentList = "subagent.list"
    /**
     * Which stored conversations in a Profile still run delegated children or background
     * processes after their turn (iOS `HermesCall.subagentRoster`, #1766): `{profile}` in,
     * `{sessions: [{session_id, subagents, background}]}` out.
     */
    const val SubagentRoster = "subagent.roster"
    const val SubagentTail = "subagent.tail"
    const val SubagentInterrupt = "subagent.interrupt"
    /** Steer one active delegated worker mid-flight (iOS #1871). */
    const val SubagentSteer = "subagent.steer"

    const val PromptSubmit = "prompt.submit"
    const val PromptCancel = "prompt.cancel"
    const val PromptSteerQueued = "prompt.steer_queued"
    const val PromptReplaceQueued = "prompt.replace_queued"
    const val PromptResumeQueue = "prompt.resume_queue"
    const val PromptResolveUnknown = "prompt.resolve_unknown"
    const val PromptBtw = "prompt.btw"
    const val PromptBackground = "prompt.background"
    const val FileAttach = "file.attach"

    const val ApprovalPending = "approval.pending"
    const val ApprovalRespond = "approval.respond"
    const val ClarifyRespond = "clarify.respond"
    const val ClarifyLock = "clarify.lock"
    const val RequestAnswer = "request.answer"
    const val ConnectionRespond = "connection.respond"

    /**
     * The bot's screen (iOS `HermesCall.display*`, `HermesCall.swift:44-61`). Every failure is
     * 5300, a refusal adding `data.code`; -32601 means the host has no such method
     * (`ScreenSession.swift:20-28`).
     */
    const val DisplayStatus = "display.status"
    const val DisplayObserve = "display.observe"
    const val DisplayLeaseAcquire = "display.lease.acquire"
    const val DisplayLeaseRelease = "display.lease.release"
    const val DisplayStart = "display.start"
    const val DisplayStop = "display.stop"

    /**
     * A Profile's plugins, as iOS `HermesCall.pluginsList` … `pluginsSettings` all name it
     * (`HermesCall.swift:519-523`): one method, with an `action` in the params. Only `remove`
     * is ported so far (`HermesCall.swift:641-642`).
     */
    const val PluginsManage = "plugins.manage"

    /**
     * Connected Apps (iOS `HermesCall.connectedApps*`, `HermesCall.swift:63-85`, names at
     * `:524-530`): the `connectors.*` RPCs for one Profile's own Nous account. A host without
     * them answers -32601; 4031 and 4032 are the screen's dead ends.
     */
    const val ConnectorsCatalog = "connectors.catalog"
    const val ConnectorsList = "connectors.list"
    const val ConnectorsConnect = "connectors.connect"
    const val ConnectorsOperationWake = "connectors.operation.wake"
    const val ConnectorsAccounts = "connectors.accounts"
    const val ConnectorsAccountsRemove = "connectors.accounts.remove"

    const val ModelOptions = "model.options"
    const val ConfigSet = "config.set"
    const val CommandsCatalog = "commands.catalog"
    const val CommandDispatch = "command.dispatch"
    const val SlashExec = "slash.exec"
    const val CompletePath = "complete.path"
    const val CompleteSlash = "complete.slash"
    const val InsightsGet = "insights.get"

    /**
     * One stateless model call outside the conversation (iOS `HermesCall.approvalSummary` /
     * `commitMessage`, `HermesCall.swift:279,583`): free `instructions`/`input`, or a
     * `template` with `variables`.
     */
    const val LlmOneshot = "llm.oneshot"

    /**
     * Group rooms (iOS `HermesCall.groups*`, `HermesCall.swift:298-317`, names at `:587-598`).
     * Carried by [HermesRoomCalls]; `groups.capabilities` answers the gate every read runs behind.
     */
    const val GroupsCapabilities = "groups.capabilities"
    const val GroupsList = "groups.list"
    const val GroupsState = "groups.state"
    const val GroupsLog = "groups.log"
    const val GroupsSend = "groups.send"
    const val GroupsStop = "groups.stop"
    const val GroupsApprove = "groups.approve"
    const val GroupsRetry = "groups.retry"
    const val GroupsDiscard = "groups.discard"
    const val GroupsCreate = "groups.create"
    const val GroupsRename = "groups.rename"
    const val GroupsDisband = "groups.disband"

    /** Frames the host sends without an id: `{"method":"event","params":{...}}`. */
    const val EventMethod = "event"

    /** The first event after attach; carries `replay_epoch` and `session_authority`. */
    const val GatewayReady = "gateway.ready"
}
