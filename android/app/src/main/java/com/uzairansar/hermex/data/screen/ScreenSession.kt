package com.uzairansar.hermex.data.screen

import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.push.PushPluginVersion
import com.uzairansar.hermex.transport.HermesCalls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import kotlin.math.min
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * One screen's attach, lease and detach, as this phone sees them.
 *
 * Port of the viewing half of iOS `ScreenSession` (`Features/Screen/ScreenSession.swift:290-1138`).
 * The sequence is iOS's:
 *  1. `open` reads the stock `display.status`. A host without a stock screen moves to the
 *     hermex-screen plugin; one that has it stays on the bot desktop.
 *  2. A screen that is off and startable (no blocker, packages installed) is started with
 *     `display.start` — iOS's Start Screen call (`ScreenSession.swift:795-814`) — so opening the
 *     Screen or Check Again brings the Bot Desktop up; a refusal shows in the host's words.
 *  3. A running screen gets a ticket and a viewer id from `display.observe`; a saved hold under
 *     an older id moves to this one by acquiring it.
 *  4. The ticket is spent on the stream's upgrade and [ScreenStream] reads frames until it ends.
 *  5. `leave` gives any hold back, always naming its ids, and closes the session's socket.
 *
 * A generation token rejects anything a stream or call from before the last `open()` or
 * `suspend()` delivers late; a lease reply about a hold still updates the saved hold, which is
 * the host's truth rather than this view's.
 *
 * Taking and handing back control is here, ported from `takeOver`, `handBack` and
 * `forceHandBack` (`ScreenSession.swift:875-985`); so are `display.start`/`display.stop` and
 * removing the plugin from this Profile (`:795-852`). Keyboard and pointer input and the
 * plugin's install/restart are still the next slice's; a `keepControl` that nudges the plugin's
 * pointer needs the input queue, so the idle prompt's button waits for it too.
 *
 * Threading: call from the session's own dispatcher (the Screen route's main scope);
 * [scope] carries the stream, the backoff waits and the idle timer.
 */
internal class ScreenSession(
    val profile: String,
    val title: String,
    private val calls: ScreenHostCalls,
    private val scope: CoroutineScope,
    private val options: Options,
) {
    /** All sixteen states of iOS `ScreenSession.Phase` (`ScreenSession.swift:298-329`). */
    sealed interface Phase {
        data object Connecting : Phase

        /** Frames are arriving. */
        data object Live : Phase

        /** The stream dropped. The last picture stays while this retries. */
        data object Reconnecting : Phase

        /** The screen isn't running, and can start. */
        data object Stopped : Phase

        /** `display.start` is on its way; the host answers when the desktop is published. */
        data object Starting : Phase

        /** The screen can't start, in the host's words. */
        data class Blocked(val reason: String) : Phase

        /** The desktop packages are missing. The command is the host's, when it has a package manager. */
        data class NeedsPackages(val command: String?) : Phase

        /** This host has no stock screen and no plugin. Nothing runs until the user consents. */
        data object PluginNotInstalled : Phase

        /** The install or the restart is on its way. */
        data object PluginBusy : Phase

        /** Installed, but this dashboard hasn't mounted it. `canRestart` when hermex-push offers it. */
        data class PluginNeedsRestart(val canRestart: Boolean) : Phase

        /** A newer host tried to mount it and failed, so the dashboard's log says why. */
        data object PluginFailed : Phase

        /** The host refuses, in the plugin's words. */
        data class HostRefused(val message: String) : Phase

        /** The driver can't do the job, in the plugin's words. */
        data class DriverProblem(val message: String) : Phase

        /** What to grant at the host. These can't be granted from a phone. */
        data class PermissionsMissing(val accessibility: Boolean, val screenRecording: Boolean) : Phase

        /** The host has no `display.*` methods. */
        data object Unavailable : Phase

        /** Retrying won't help until something changes on the host or in front of it. */
        data object Failed : Phase
    }

    enum class Control {
        Bot,

        /** This phone holds it. */
        Mine,

        /** A person holds it from somewhere else, or from an app that never handed back. */
        Other,
    }

    /** One thing that happened which the state alone doesn't explain (S4's notices read these). */
    enum class Notice {
        SomeoneTookOver,
        HandedBackAutomatically,
        ReturnedToBot,
        TakeOverFailed,
        HandBackFailed,
        ForceFailed,
        StopFailed,
        PluginActionFailed,
    }

    /**
     * The session's dependencies. [holds], [serverKey] and [socketFactory] have no sensible
     * default, so a session is never built without them; the rest keep iOS's values.
     */
    class Options(
        /** iOS `ScreenHoldStore.shared`, one encrypted entry per server (`ScreenControl.swift:49-95`). */
        val holds: ScreenHoldStore,
        /** The server's address, the key that store scopes a hold by. */
        val serverKey: String,
        /** The stream's socket, which a test scripts (`RFBClient.swift:49-50`'s `RFBSocket`). */
        val socketFactory: (url: String) -> RfbSocket,
        /** 1/2/4/8/16/30 s, iOS `Options.backoff` (`ScreenSession.swift:353`). */
        val backoff: List<Duration> = DEFAULT_BACKOFF,
        val stream: ScreenStream.Options = ScreenStream.Options(),
        /** iOS `Options.now`; tests script it so the idle limit can pass instantly. */
        val now: () -> Long = System::currentTimeMillis,
        val idlePrompt: Duration = ScreenIdlePolicy.PROMPT,
        val idleLimit: Duration = ScreenIdlePolicy.LIMIT,
        /** How soon a hand-back at the limit that failed tries again (`:358`). */
        val idleRetry: Duration = 15.seconds,
        /** How long before reading a missing plugin's route again, since a hot-mount can be in flight. */
        val pluginRecheck: Duration = 1.seconds,
        /** How often an open host stream re-reads whether its screen is locked. */
        val lockPoll: Duration = 20.seconds,
        val latestRelease: suspend () -> HermexScreenRelease? = { ScreenPlugin.latestRelease.latest() },
    )

    /** The picture the canvas draws; kept outside the flows so frames never invalidate Compose. */
    class ScreenFrames {
        var latest: RfbFrame? = null
            private set

        /** Bumped when the picture's shape changes, so the canvas re-fits. */
        var sizeChanges: Int = 0
            private set

        fun show(frame: RfbFrame) {
            if (latest?.width != frame.width || latest?.height != frame.height) sizeChanges += 1
            latest = frame
        }
    }

    private val phaseFlow = MutableStateFlow<Phase>(Phase.Connecting)
    private val controlFlow = MutableStateFlow(Control.Bot)
    private val sourceFlow = MutableStateFlow(ScreenSource.BotDesktop)
    private val noticeFlow = MutableStateFlow<Notice?>(null)
    private val hostLockedFlow = MutableStateFlow(false)
    private val canUnlockHostFlow = MutableStateFlow(false)
    private val askingStillThereFlow = MutableStateFlow(false)
    private val pluginUpdateFlow = MutableStateFlow<HermexScreenRelease?>(null)

    val phase: StateFlow<Phase> = phaseFlow.asStateFlow()
    val control: StateFlow<Control> = controlFlow.asStateFlow()
    val source: StateFlow<ScreenSource> = sourceFlow.asStateFlow()
    val notice: StateFlow<Notice?> = noticeFlow.asStateFlow()
    val isHostLocked: StateFlow<Boolean> = hostLockedFlow.asStateFlow()
    val canUnlockHost: StateFlow<Boolean> = canUnlockHostFlow.asStateFlow()
    val isAskingStillThere: StateFlow<Boolean> = askingStillThereFlow.asStateFlow()
    val pluginUpdate: StateFlow<HermexScreenRelease?> = pluginUpdateFlow.asStateFlow()

    private val latchedModifiersFlow = MutableStateFlow<Set<ScreenKey>>(emptySet())
    val latchedModifiers: StateFlow<Set<ScreenKey>> = latchedModifiersFlow.asStateFlow()

    val frames = ScreenFrames()

    /** Where the trackpad's pointer is, in framebuffer pixels (`ScreenSession.swift:422-423`). */
    private var pointer: Pair<Int, Int>? = null
    /** Input waiting for the socket (`ScreenInput.swift`'s `ScreenInputQueue`). */
    private var input = ScreenInputQueue()

    /**
     * A pump is running, or about to: set before the launch, so it doesn't depend on the job
     * reference surviving `scope.launch` returning. The app's scope is `Dispatchers.Main.immediate`,
     * so a pump whose send never suspends finishes before the launch returns, and a job assigned
     * afterwards would stay non-null for good and swallow every later gesture (#597).
     */
    private var isPumpingInput = false

    private var generation = 0
    private var stream: Job? = null
    /** Attempts since the last frame, which picks the next wait. */
    private var failures = 0
    /** Host captures in a row that failed before a frame, after a status that found nothing wrong. */
    private var blindCaptureFailures = 0
    /** Wakes a backoff wait early when the network changes. */
    private var wait: Job? = null
    /** The id this gateway connection minted, and what `display.lease` calls this screen. */
    private var viewerId: String? = null
    private var profileKey: String? = null
    private var reading: ScreenStream? = null
    /** The stream's handshake is done. */
    private var isStreamReady = false
    private var lockWatch: Job? = null
    private var updateCheck: Job? = null
    private var restartAfterHandBack: Int? = null
    private var idleTimer: Job? = null
    /** Newer than the saved hold's while this view is open; null until it has seen the hold. */
    private var lastInput: Long? = null
    /** A release is on its way, so its own `display.lease` event isn't news. */
    private var isReleasing = false
    /** This open already asked the host to start the screen, so a refusal can't loop. */
    private var startRequested = false

    private val hold: ScreenHold?
        get() = options.holds.hold(options.serverKey, profile)

    // MARK: - Lifetime

    /**
     * Starts or restarts the stream. Opening a Screen whose Bot Desktop is off starts it (#556):
     * this is what "Check Again" and the route's first compose call.
     */
    fun open() = open(autoStart = true)

    /**
     * [open], with [autoStart] false for a re-read that must not start anything: after a Stop the
     * screen stays off (`ScreenSession.swift:795-814`), and a plugin action or a lost reply only
     * reads the host again.
     */
    private fun open(autoStart: Boolean) {
        stopStream()
        failures = 0
        blindCaptureFailures = 0
        startRequested = !autoStart
        if (phase.value != Phase.Live && phase.value != Phase.Reconnecting) setPhase(Phase.Connecting)
        val owner = generation
        stream = scope.launch { run(owner) }
    }

    /**
     * The app went to the background: the stream stops and control stays. The close is not a
     * clean one ([RfbSocket.close]), and the saved hold carries the last input time so a phone
     * that never returns still errs early.
     */
    fun suspend() {
        persistLastInput()
        stopStream()
        idleTimer?.cancel()
        calls.close()
        if (phase.value == Phase.Live) setPhase(Phase.Reconnecting)
        // Going to the background ended the call, so the state needs reading again on return.
        if (phase.value == Phase.Starting) setPhase(Phase.Connecting)
    }

    /**
     * The app came back to the front. A live stream and a Start still on its way carry on;
     * anything else reads the state again.
     */
    fun returnToForeground() {
        if (phase.value == Phase.Live || phase.value == Phase.Starting) return
        open()
    }

    /**
     * The view closed. Any saved hold hands back, then this view's part of the socket ends.
     */
    fun leave() {
        stopStream()
        updateCheck?.cancel()
        idleTimer?.cancel()
        val hold = hold
        if (hold == null) {
            calls.close()
            return
        }
        setControl(Control.Bot)
        scope.launch {
            // Only what this view took: the store is shared, and a reopened Screen may hold it by now.
            release(hold, owner = null)
            calls.close()
        }
    }

    /** Retries now rather than at the end of the wait: a new path often fixes a dropped stream. */
    fun networkDidChange() {
        wait?.cancel()
    }

    private fun stopStream() {
        generation += 1
        stream?.cancel()
        stream = null
        lockWatch?.cancel()
        lockWatch = null
        wait?.cancel()
        wait = null
        endStream()
        viewerId = null
    }

    private fun endStream() {
        reading = null
        isStreamReady = false
        input = ScreenInputQueue()
    }

    private fun setPhase(phase: Phase) {
        if (phaseFlow.value != phase) phaseFlow.value = phase
    }

    private fun setControl(control: Control) {
        if (controlFlow.value != control) controlFlow.value = control
    }

    private fun setSource(source: ScreenSource) {
        if (sourceFlow.value != source) sourceFlow.value = source
    }

    // MARK: - Stream

    private suspend fun run(owner: Int) {
        while (owner == generation) {
            try {
                streamOnce(owner)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                if (owner != generation) return
                val sawFrame = isStreamReady
                endStream()
                when (val outcome = outcomeOf(error, sourceFlow.value)) {
                    is ScreenStreamOutcome.Settled -> {
                        setPhase(outcome.phase)
                        return
                    }

                    // Last Take Over wins: this viewer drops to watching, on a new ticket.
                    ScreenStreamOutcome.Evicted -> {
                        forgetHold(Notice.SomeoneTookOver, Control.Other)
                        continue
                    }

                    // The plugin's own timer, which runs whether or not the phone is connected.
                    ScreenStreamOutcome.HandedBack -> {
                        forgetHold(Notice.HandedBackAutomatically, Control.Bot)
                        continue
                    }

                    // A spent or expired ticket: a new one fixes it, once.
                    ScreenStreamOutcome.Reopen -> if (failures == 0) {
                        failures = 1
                        continue
                    }

                    // The plugin gave no reason, so a second failure in a row stops the loop
                    // rather than reconnecting over a blank picture forever.
                    ScreenStreamOutcome.CaptureFailed -> if (!sawFrame) {
                        blindCaptureFailures += 1
                        if (blindCaptureFailures >= 2) {
                            setPhase(Phase.DriverProblem(CAPTURE_FAILED))
                            return
                        }
                    }

                    ScreenStreamOutcome.Retry -> Unit
                }
            }
            if (owner != generation) return
            setPhase(Phase.Reconnecting)
            val wait = options.backoff[min(failures, options.backoff.size - 1)]
            failures += 1
            pause(wait)
        }
    }

    /**
     * One pass: reads the state and, while the screen runs, streams until the stream ends.
     * A screen that is off and can start is started first (`display.start`), as iOS's Start
     * Screen does; a blocked or package-less host never asks. Returns only for a state with
     * nothing to stream.
     */
    private suspend fun streamOnce(owner: Int) {
        // Always the stock read: it's what decides which kind of screen this is.
        var status = calls.status(ScreenSource.BotDesktop)
        if (owner != generation) return
        profileKey = status.profileKey
        if (!status.supported) {
            settleHost(status, owner)
            streamFrom(ScreenSource.HostDesktop, owner)
            return
        }
        setSource(ScreenSource.BotDesktop)
        if (!status.running) {
            // Stopping a screen ends its lease, so a hold from before that is over.
            settleBlockedControl(status.lease)
            val settled = status.settledPhase()
            // Only a screen that can start is asked: a blocker or missing packages is the
            // host's answer already, and a second read of the same state must not loop.
            if (settled == Phase.Stopped && !startRequested) {
                startRequested = true
                status = startDesktop(owner)
                if (owner != generation) return
                profileKey = status.profileKey
                if (!status.running) {
                    settleBlockedControl(status.lease)
                    throw ScreenStreamEnd(status.settledPhase())
                }
            } else {
                throw ScreenStreamEnd(settled)
            }
        }
        streamFrom(ScreenSource.BotDesktop, owner)
    }

    /**
     * Asks the host to start the Bot Desktop and returns the status it answers with. iOS
     * `ScreenSession.start` (`ScreenSession.swift:795-814`): the phase reads "Starting the
     * screen" while the call is out; a `5300` refusal shows the host's own words (a blocker such
     * as too little memory, or packages to install), and any other failure settles as `.failed`.
     */
    private suspend fun startDesktop(owner: Int): ScreenStatus {
        setPhase(Phase.Starting)
        try {
            calls.start(ScreenSource.BotDesktop)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (refusal: ScreenRefusal) {
            throw ScreenStreamEnd(refusal.startPhase())
        } catch (_: Throwable) {
            throw ScreenStreamEnd(Phase.Failed)
        }
        if (owner != generation) throw CancellationException()
        return calls.status(ScreenSource.BotDesktop)
    }

    /**
     * A host with no stock screen. Reads the plugin's route, and throws the state to show unless
     * the plugin is ready to stream.
     */
    private suspend fun settleHost(stock: ScreenStatus, owner: Int) {
        setSource(ScreenSource.HostDesktop)
        var state = calls.pluginState()
        if (state == ScreenPlugin.State.NotMounted) {
            delay(options.pluginRecheck)
            state = calls.pluginState()
        }
        val loaded = if (state == ScreenPlugin.State.Live) runCatching { calls.pluginVersion() }.getOrNull() else null
        if (owner != generation) throw CancellationException()
        if (state != ScreenPlugin.State.Live) settleBlockedControl(stock.lease)
        offerUpdate(loaded, owner)
        when (state) {
            ScreenPlugin.State.Live -> Unit
            ScreenPlugin.State.NotInstalled -> throw ScreenStreamEnd(Phase.PluginNotInstalled)
            ScreenPlugin.State.NotMounted -> throw ScreenStreamEnd(
                Phase.PluginNeedsRestart(canRestart = runCatching { calls.restartCanRestart() }.getOrDefault(false)),
            )
            ScreenPlugin.State.FailedToLoad -> throw ScreenStreamEnd(Phase.PluginFailed)
        }
        val status = calls.status(ScreenSource.HostDesktop)
        val facts = status.host ?: throw CancellationException()
        if (owner != generation) throw CancellationException()
        if (facts.refusal != null || facts.driverProblem != null ||
            facts.lacksAccessibility || facts.lacksScreenRecording
        ) {
            settleBlockedControl(status.lease)
        }
        facts.refusal?.let { throw ScreenStreamEnd(Phase.HostRefused(it)) }
        facts.driverProblem?.let { throw ScreenStreamEnd(Phase.DriverProblem(it)) }
        if (facts.lacksAccessibility || facts.lacksScreenRecording) {
            throw ScreenStreamEnd(
                Phase.PermissionsMissing(
                    accessibility = facts.lacksAccessibility,
                    screenRecording = facts.lacksScreenRecording,
                ),
            )
        }
        apply(facts)
    }

    private fun apply(facts: ScreenHostFacts) {
        if (hostLockedFlow.value != facts.isLocked) hostLockedFlow.value = facts.isLocked
        if (canUnlockHostFlow.value != facts.canUnlock) canUnlockHostFlow.value = facts.canUnlock
    }

    /** A screen can lock or unlock while its stream runs, and only `/status` says so. */
    private fun watchHostLock(owner: Int) {
        lockWatch?.cancel()
        lockWatch = scope.launch {
            while (true) {
                delay(options.lockPoll)
                if (owner != generation) return@launch
                val status = try {
                    calls.status(ScreenSource.HostDesktop)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    continue
                }
                if (owner != generation) continue
                status.host?.let { apply(it) }
            }
        }
    }

    private fun offerUpdate(loaded: PushPluginVersion?, owner: Int) {
        updateCheck?.cancel()
        val existing = pluginUpdateFlow.value
        if (existing != null && loaded?.let { existing.version > it } != true) pluginUpdateFlow.value = null
        if (loaded == null) return
        val latest = options.latestRelease
        updateCheck = scope.launch {
            val release = latest()
            if (!isActive || owner != generation) return@launch
            val offer = release?.takeIf { it.version > loaded }
            val installed = if (offer == null) null else runCatching { calls.installedPluginVersion() }.getOrNull()
            if (!isActive || owner != generation) return@launch
            if (installed != null && installed > loaded) {
                pluginUpdateFlow.value = null
                awaitRestart(owner)
                return@launch
            }
            if (pluginUpdateFlow.value != offer) pluginUpdateFlow.value = offer
        }
    }

    private suspend fun awaitRestart(owner: Int) {
        if (controlFlow.value != Control.Bot || hold != null) {
            restartAfterHandBack = owner
            return
        }
        val canRestart = runCatching { calls.restartCanRestart() }.getOrDefault(false)
        val status = runCatching { calls.status(ScreenSource.HostDesktop) }.getOrNull()
        if (status?.lease?.holder == ScreenLease.Holder.Human || owner != generation) return
        if (controlFlow.value != Control.Bot || hold != null) {
            restartAfterHandBack = owner
            return
        }
        stopStream()
        setPhase(Phase.PluginNeedsRestart(canRestart))
    }

    /** Spends a ticket on [source]'s stream, and reads frames until it ends. */
    private suspend fun streamFrom(source: ScreenSource, owner: Int) {
        val observed = calls.observe(source)
        if (owner != generation) return
        viewerId = observed.viewerId
        settleControl(observed, owner)
        if (owner != generation) return
        val url = calls.streamUrl(source, observed.ticket)
        if (owner != generation) return
        val stream = ScreenStream(
            socket = options.socketFactory(url),
            jpegDecoder = calls.jpegDecoder(),
            options = options.stream,
        ) { frame -> deliver(frame, owner) }
        reading = stream
        if (source == ScreenSource.HostDesktop) watchHostLock(owner)
        stream.run()
    }

    /**
     * Works out who holds the screen after a new socket, and takes back a hold this phone still
     * has. A new socket means a new viewer id, so a hold under the old one moves to the new one
     * without a prompt.
     */
    private suspend fun settleControl(observed: ScreenObservation, owner: Int) {
        val lease = observed.status.lease
        val hold = hold
        if (hold == null) {
            setControl(if (lease.holder == ScreenLease.Holder.Human) Control.Other else Control.Bot)
            return
        }
        val holder = hold.holder(lease)
        if (holder == null) {
            settleLostHold(lease)
            return
        }
        // This view's own input counts: the saved time only moves when the app leaves the foreground.
        val last = maxOf(hold.lastInputEpochMillis, lastInput ?: Long.MIN_VALUE)
        if (ScreenIdlePolicy.isAtLimit(last, options.now())) {
            release(hold, owner)
            if (this.hold == null) noticeFlow.value = Notice.HandedBackAutomatically else setControl(Control.Mine)
            return
        }
        val moving = ScreenHold(listOf(holder, observed.viewerId), true, last, sourceFlow.value)
        options.holds.save(moving, options.serverKey, profile)
        val taken = calls.acquire(sourceFlow.value, observed.viewerId)
        if (!taken.isHeldBy(observed.viewerId)) return
        options.holds.save(
            ScreenHold(listOf(observed.viewerId), true, last, sourceFlow.value),
            options.serverKey,
            profile,
        )
        if (owner != generation) return
        lastInput = last
        setControl(Control.Mine)
        startIdleTimer()
    }

    /** Who holds a screen in a state with no stream, so its force Hand Back would show there too. */
    private fun settleBlockedControl(lease: ScreenLease) {
        val hold = hold
        when {
            hold?.holder(lease) != null -> setControl(Control.Mine)
            hold != null -> settleLostHold(lease)
            else -> setControl(if (lease.holder == ScreenLease.Holder.Human) Control.Other else Control.Bot)
        }
    }

    /**
     * A saved hold the host doesn't show: handed back or taken while this phone was away, or an
     * acquire that never landed, which goes quietly.
     */
    private fun settleLostHold(lease: ScreenLease) {
        val hold = hold ?: return
        if (hold.holder(lease) != null) return
        forgetHold(
            notice = if (!hold.isConfirmed) null else if (lease.holder == ScreenLease.Holder.Human) {
                Notice.SomeoneTookOver
            } else {
                Notice.ReturnedToBot
            },
            control = if (lease.holder == ScreenLease.Holder.Human) Control.Other else Control.Bot,
        )
    }

    private suspend fun deliver(frame: RfbFrame, owner: Int) {
        if (owner != generation) return
        frames.show(frame)
        failures = 0
        blindCaptureFailures = 0
        isStreamReady = true
        setPhase(Phase.Live)
    }

    private suspend fun pause(duration: Duration) {
        val job = scope.launch { delay(duration) }
        wait = job
        try {
            job.join()
        } finally {
            if (wait === job) wait = null
        }
    }

    // MARK: - Control

    /**
     * Take Over. The bot's tools answer `human_has_control` from the host's reply on. The hold is
     * saved first, so a phone that suspends before the reply can still find it on return
     * (`ScreenSession.swift:875-911`).
     */
    fun takeOver() {
        val viewer = viewerId ?: return
        val owner = generation
        val taken = options.now()
        val source = sourceFlow.value
        options.holds.save(
            ScreenHold(listOf(viewer), isConfirmed = false, lastInputEpochMillis = taken, source = source),
            options.serverKey,
            profile,
        )
        scope.launch {
            try {
                val lease = calls.acquire(source, viewer)
                if (!lease.isHeldBy(viewer)) {
                    // iOS's `BotFailure.unsupported`: the host took it but won't say this id holds it.
                    options.holds.forget(listOf(viewer), options.serverKey, profile)
                    if (owner == generation) noticeFlow.value = Notice.TakeOverFailed
                    return@launch
                }
                // A late reply can't replace what's been saved since, or bring back what's been released.
                if (hold?.viewerIds == listOf(viewer)) {
                    options.holds.save(
                        ScreenHold(listOf(viewer), isConfirmed = true, lastInputEpochMillis = taken, source = source),
                        options.serverKey,
                        profile,
                    )
                }
                if (owner != generation) return@launch
                lastInput = taken
                noticeFlow.value = null
                setControl(Control.Mine)
                startIdleTimer()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: ScreenRefusal) {
                // The host answered no.
                options.holds.forget(listOf(viewer), options.serverKey, profile)
                if (owner == generation) noticeFlow.value = Notice.TakeOverFailed
            } catch (refused: ApiError.Http) {
                if (refused.statusCode == 409) {
                    // The plugin's `viewer_mismatch`: this connection's `/observe` didn't mint it.
                    options.holds.forget(listOf(viewer), options.serverKey, profile)
                    if (owner == generation) noticeFlow.value = Notice.TakeOverFailed
                } else {
                    // The reply was lost, so it may have landed. The next status read settles that.
                    if (owner == generation) {
                        noticeFlow.value = Notice.TakeOverFailed
                        restart()
                    }
                }
            } catch (_: Throwable) {
                // The reply was lost, so it may have landed. The next status read settles that.
                if (owner == generation) {
                    noticeFlow.value = Notice.TakeOverFailed
                    restart()
                }
            }
        }
    }

    /** Hand Back. It counts as done only when the host's lease says this phone no longer holds. */
    fun handBack() {
        val hold = hold ?: return
        val owner = generation
        scope.launch { release(hold, owner) }
    }

    /**
     * Clears whoever holds the screen, for a takeover nobody will end: the bot is blocked until
     * someone does, and stock leases never expire. It sends no id, so it needs no hold of its own
     * (`ScreenSession.swift:920-936`).
     */
    fun forceHandBack() {
        val owner = generation
        scope.launch {
            try {
                val lease = calls.releaseAny(sourceFlow.value)
                options.holds.save(null, options.serverKey, profile)
                if (owner != generation) return@launch
                apply(lease)
                noticeFlow.value = null
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                if (owner != generation) return@launch
                noticeFlow.value = Notice.ForceFailed
            }
        }
    }

    /** Re-reads the host after a reply that may have landed (`ScreenSession.swift:503-506`). */
    private fun restart() {
        if (stream == null) return
        open(autoStart = false)
    }

    // MARK: - Start and stop

    /**
     * iOS `ScreenSession.start` (`ScreenSession.swift:795-814`): stops the stream, asks the host
     * to start the Bot Desktop, and opens again once it answers. A `5300` refusal shows in the
     * host's words; any other failure settles as "Couldn't show the screen". Opening the Screen
     * starts a Bot Desktop that is off on its own (see [streamOnce]); this is the explicit retry.
     */
    fun start() {
        stopStream()
        setPhase(Phase.Starting)
        val owner = generation
        stream = scope.launch {
            try {
                calls.start(sourceFlow.value)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (refusal: ScreenRefusal) {
                if (owner != generation) return@launch
                setPhase(refusal.startPhase())
                return@launch
            } catch (_: Throwable) {
                if (owner != generation) return@launch
                setPhase(Phase.Failed)
                return@launch
            }
            if (owner != generation) return@launch
            open(autoStart = false)
        }
    }

    /**
     * Stops the screen. Only offered to someone not holding it, and `force` overrides another
     * person's takeover, which the view confirms first (`ScreenSession.swift:795-814`). The read
     * after it only settles the state: a Stop leaves the screen off until someone opens it again.
     */
    fun stopScreen(force: Boolean) {
        stopStream()
        noticeFlow.value = null
        val owner = generation
        stream = scope.launch {
            try {
                calls.stop(sourceFlow.value, force)
                if (owner != generation) return@launch
                open(autoStart = false)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                if (owner != generation) return@launch
                noticeFlow.value = Notice.StopFailed
                open(autoStart = false)
            }
        }
    }

    // MARK: - The plugin

    /**
     * Removes hermex-screen from this Profile (`ScreenSession.swift:834-852`). Hermes runs no
     * plugin code on removal, so a hold has to go first, or it would stay held with nothing left
     * to end it. And someone can take over while the confirmation is open, which removing the
     * plugin would leave stranded.
     */
    fun removePlugin() {
        val hold = hold
        runPluginAction {
            if (hold != null) {
                val lease = calls.release(hold.source, hold.viewerIds)
                if (hold.holder(lease) != null) throw unsupported()
            }
            // Someone can take over while the confirmation is open. Removing the plugin then
            // would leave their takeover with nothing to end it.
            if (calls.status(ScreenSource.HostDesktop).lease.holder == ScreenLease.Holder.Human) throw unsupported()
            options.holds.save(null, options.serverKey, profile)
            calls.removePlugin()
        }
    }

    /** Installs hermex-screen at the latest release commit, else the pinned one (#1853). */
    fun installPlugin() {
        val latest = options.latestRelease
        runPluginAction {
            val commit = latest()?.commit ?: ScreenPlugin.PINNED_COMMIT
            if (!calls.installPlugin(commit)) throw unsupported()
        }
    }

    /** Updates hermex-screen to the offered release, ending on the restart prompt (#1853/#1855). */
    fun updatePlugin() {
        val release = pluginUpdateFlow.value ?: return
        runPluginActionReturning {
            handBackBeforeChangingPlugin()
            val loaded = runCatching { calls.pluginVersion() }.getOrNull()
            if (loaded == null || release.version <= loaded) {
                pluginUpdateFlow.value = null
                return@runPluginActionReturning null
            }
            val installed = runCatching { calls.installedPluginVersion() }.getOrNull()
            if (installed == null || installed <= loaded) {
                if (!calls.installPlugin(release.commit)) throw unsupported()
            }
            pluginUpdateFlow.value = null
            Phase.PluginNeedsRestart(canRestart = runCatching { calls.restartCanRestart() }.getOrDefault(false))
        }
    }

    private suspend fun handBackBeforeChangingPlugin() {
        val hold = hold
        if (hold != null) {
            val lease = calls.release(hold.source, hold.viewerIds)
            if (hold.holder(lease) != null) throw unsupported()
        }
        if (calls.status(ScreenSource.HostDesktop).lease.holder == ScreenLease.Holder.Human) throw unsupported()
        options.holds.save(null, options.serverKey, profile)
    }

    /**
     * Whether the plugin can be offered for removal: known to be on the host, with nobody's
     * takeover on it, which removing it would leave stranded (`ScreenSession.swift:1024-1034`).
     */
    val canRemovePlugin: Boolean
        get() {
            if (sourceFlow.value != ScreenSource.HostDesktop) return false
            if (controlFlow.value != Control.Bot) return false
            if (hold != null) return false
            return when (phaseFlow.value) {
                Phase.Live,
                Phase.Reconnecting,
                is Phase.PluginNeedsRestart,
                Phase.PluginFailed,
                is Phase.HostRefused,
                is Phase.DriverProblem,
                is Phase.PermissionsMissing,
                -> true

                else -> false
            }
        }

    /** iOS v2.5.0 `canManagePlugin`: removal or update, with nobody's takeover on it. */
    val canManagePlugin: Boolean get() = canRemovePlugin

    /** iOS's `runPluginAction` (`ScreenSession.swift:854-871`): busy, act, then read the host again. */
    private fun runPluginAction(action: suspend () -> Unit) {
        runPluginActionReturning {
            action()
            null
        }
    }

    private fun runPluginActionReturning(action: suspend () -> Phase?) {
        stopStream()
        updateCheck?.cancel()
        setPhase(Phase.PluginBusy)
        noticeFlow.value = null
        val owner = generation
        stream = scope.launch {
            try {
                val settled = action()
                if (owner != generation) return@launch
                if (settled != null) setPhase(settled) else open(autoStart = false)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                if (owner != generation) return@launch
                noticeFlow.value = Notice.PluginActionFailed
                open(autoStart = false)
            }
        }
    }

    /** iOS `BotFailure.unsupported`: the host took it but won't say this id holds it. */
    private fun unsupported(): ScreenRefusal = ScreenRefusal(
        ScreenCallFailure(HermesCalls.ERROR_DISPLAY, refusal = null, message = null),
    )

    // MARK: - Lease

    /**
     * The `display.lease` event reaches every attached screen, and may repeat a reply already
     * read. S4's socket callback passes the whole event.
     */
    fun handleEvent(event: JsonObject) {
        val key = profileKey ?: return
        if (event.stringAt("type") != "display.lease") return
        val payload = event.objectAt("payload") ?: return
        if (payload.stringAt("profile_key") != key) return
        apply(ScreenLease.parse(payload.objectAt("lease")))
    }

    private fun apply(lease: ScreenLease) {
        val viewer = viewerId
        when {
            viewer != null && lease.isHeldBy(viewer) -> setControl(Control.Mine)
            isReleasing && lease.holder == ScreenLease.Holder.Agent -> setControl(Control.Bot)
            controlFlow.value == Control.Mine -> forgetHold(
                notice = if (lease.holder == ScreenLease.Holder.Human) Notice.SomeoneTookOver else Notice.ReturnedToBot,
                control = if (lease.holder == ScreenLease.Holder.Human) Control.Other else Control.Bot,
            )

            else -> setControl(if (lease.holder == ScreenLease.Holder.Human) Control.Other else Control.Bot)
        }
    }

    /**
     * Releases [hold], always naming its ids: the host releases one only if it still holds, and
     * `force` lets a new connection's call through. A hand-back counts as done only when the
     * host's lease says this phone no longer holds.
     */
    private suspend fun release(hold: ScreenHold, owner: Int?) {
        isReleasing = true
        try {
            val lease = calls.release(hold.source, hold.viewerIds)
            options.holds.forget(hold.viewerIds, options.serverKey, profile)
            if (owner != null && owner != generation) return
            idleTimer?.cancel()
            askingStillThereFlow.value = false
            latchedModifiersFlow.value = emptySet()
            setControl(if (lease.holder == ScreenLease.Holder.Human) Control.Other else Control.Bot)
            maybeRestartAfterHandBack()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            if (owner != null && owner != generation) return
            noticeFlow.value = Notice.HandBackFailed
        } finally {
            isReleasing = false
        }
    }

    private fun maybeRestartAfterHandBack() {
        val owner = generation
        if (restartAfterHandBack != owner) return
        restartAfterHandBack = null
        updateCheck?.cancel()
        updateCheck = scope.launch { awaitRestart(owner) }
    }

    private fun forgetHold(notice: Notice?, control: Control) {
        options.holds.save(null, options.serverKey, profile)
        idleTimer?.cancel()
        askingStillThereFlow.value = false
        latchedModifiersFlow.value = emptySet()
        noticeFlow.value = notice
        setControl(control)
    }

    // MARK: - Input

    /**
     * Sends only while this phone holds control and a stream is up. Input isn't queued across a
     * reconnect: keys typed into nothing would land long after the user stopped looking
     * (`ScreenSession.swift:1047-1052`).
     */
    private val canSendInput: Boolean
        get() = controlFlow.value == Control.Mine && isStreamReady

    /** Moves the pointer by a trackpad's motion, kept on the picture. It starts at the center. */
    fun movePointer(byX: Int, byY: Int, buttons: Int = 0) {
        if (!canSendInput) return
        val image = frames.latest ?: return
        val from = pointer ?: (image.width / 2 to image.height / 2)
        movePointerTo(from.first + byX, from.second + byY, buttons)
    }

    /**
     * Puts the pointer where a finger touched the picture (#613): the touch panel's drag
     * follows the finger in framebuffer pixels, while the trackpad's [movePointer] is relative
     * to where the pointer already is. Both keep the pointer on the picture and send only
     * while this phone holds control (`ScreenInput.swift`'s `movePointer` with an absolute
     * destination).
     */
    fun movePointerTo(x: Int, y: Int, buttons: Int = 0) {
        if (!canSendInput) return
        val image = frames.latest ?: return
        noteActivity()
        val to = x.coerceIn(0, image.width - 1) to y.coerceIn(0, image.height - 1)
        pointer = to
        input.movePointer(to.first, to.second, buttons)
        pumpInput()
    }

    /** A press and release of [button] where the trackpad's pointer is. */
    fun clickAtPointer(button: Int) {
        val image = frames.latest ?: return
        val at = pointer ?: (image.width / 2 to image.height / 2)
        click(at.first, at.second, button)
    }

    /** A press and release of [button] at [x],[y], with any latched modifiers held around it. */
    fun click(x: Int, y: Int, button: Int) {
        if (!canSendInput) return
        noteActivity()
        pointer = x to y
        withLatchedModifiers {
            input.movePointer(x, y, 0)
            input.append(RfbInputMessage.pointer(x, y, button))
            input.append(RfbInputMessage.pointer(x, y, 0))
        }
        pumpInput()
    }

    /** One tap of [key], with any latched modifiers held around it. */
    fun press(key: ScreenKey) {
        if (!canSendInput) return
        noteActivity()
        withLatchedModifiers {
            input.append(RfbInputMessage.key(key, down = true))
            input.append(RfbInputMessage.key(key, down = false))
        }
        pumpInput()
    }

    /** Text from the on-screen keyboard, Paste or AutoFill, a key at a time, in the order typed. */
    fun type(text: String) {
        var index = 0
        while (index < text.length) {
            val codePoint = Character.codePointAt(text, index)
            ScreenKey.typing(codePoint)?.let { press(it) }
            index += Character.charCount(codePoint)
        }
    }

    /**
     * A hardware key going down or up, passed through as it happens. The system ends every press
     * before the app leaves the foreground, so none stays down on the host.
     */
    fun hardwareKey(key: ScreenKey, down: Boolean) {
        if (!canSendInput) return
        noteActivity()
        input.append(RfbInputMessage.key(key, down = down))
        pumpInput()
    }

    fun toggleModifier(key: ScreenKey) {
        val current = latchedModifiersFlow.value
        latchedModifiersFlow.value = if (key in current) current - key else current + key
    }

    private fun withLatchedModifiers(body: () -> Unit) {
        val modifiers = latchedModifiersFlow.value
        for (modifier in modifiers) input.append(RfbInputMessage.key(modifier, down = true))
        body()
        for (modifier in modifiers) input.append(RfbInputMessage.key(modifier, down = false))
        if (modifiers.isNotEmpty()) latchedModifiersFlow.value = emptySet()
    }

    /** One send at a time. What piles up during a send goes out in the next frame. */
    private fun pumpInput() {
        if (isPumpingInput) return
        isPumpingInput = true
        scope.launch {
            try {
                while (!input.isEmpty) {
                    val batch = input.drain()
                    val stream = reading ?: break
                    try {
                        stream.send(batch)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (_: Throwable) {
                        // A failed send is the stream's to report, through its read.
                    }
                }
            } finally {
                isPumpingInput = false
            }
        }
    }

    /** Every input (`ScreenSession.swift:1037-1040`). */
    fun noteActivity() {
        lastInput = options.now()
        if (askingStillThereFlow.value) askingStillThereFlow.value = false
    }

    /**
     * "Keep Control". A plugin's timer runs on the host and counts only input it receives, so a
     * host's also hears a pointer move to where the pointer already is. A stock host has no
     * timer (`ScreenSession.swift:1017-1021`).
     */
    fun keepControl() {
        noteActivity()
        if (sourceFlow.value == ScreenSource.HostDesktop) movePointer(0, 0)
    }

    // MARK: - Idle

    /**
     * "Still there?" at the prompt, and a hand-back at the limit. The stock host has no timer of
     * its own, so this only runs while the app is open; `suspend` and `settleControl` cover the rest.
     */
    private fun startIdleTimer() {
        idleTimer?.cancel()
        val owner = generation
        idleTimer = scope.launch {
            while (owner == generation && controlFlow.value == Control.Mine) {
                val now = options.now()
                val elapsed = now - (lastInput ?: now)
                if (elapsed >= options.idleLimit.inWholeMilliseconds) {
                    val hold = hold ?: return@launch
                    release(hold, owner)
                    if (controlFlow.value != Control.Mine) {
                        noticeFlow.value = Notice.HandedBackAutomatically
                        askingStillThereFlow.value = false
                        return@launch
                    }
                    // It didn't go through, and a stock lease never expires: try again until it does.
                    delay(options.idleRetry)
                    continue
                }
                val isPast = elapsed >= options.idlePrompt.inWholeMilliseconds
                if (isPast != askingStillThereFlow.value) askingStillThereFlow.value = isPast
                val next = if (isPast) options.idleLimit else options.idlePrompt
                delay((next.inWholeMilliseconds - elapsed).coerceAtLeast(1))
            }
        }
    }

    private fun persistLastInput() {
        val lastInput = lastInput ?: return
        if (controlFlow.value != Control.Mine) return
        val hold = hold ?: return
        options.holds.save(hold.copy(lastInputEpochMillis = lastInput), options.serverKey, profile)
    }

    companion object {
        /** iOS `Options.backoff` (`ScreenSession.swift:353`): [1, 2, 4, 8, 16, 30] seconds. */
        val DEFAULT_BACKOFF: List<Duration> = listOf(1, 2, 4, 8, 16, 30).map { it.seconds }

        /** iOS's own words for a host whose driver cannot capture (`ScreenSession.swift:567`); S4 localizes them. */
        const val CAPTURE_FAILED = "This computer's driver couldn't capture the screen."
    }
}

/**
 * The host as a screen needs it: `display.*` over the gateway, the plugin's REST routes, and the
 * stream's upgrade. Everything above this is unaware which kind of host answers.
 *
 * The implementation S4 supplies owns the host connection (iOS `BotClient`): it dials it before
 * the first call, closes it on [close], falls back to the stock status when the plugin route
 * answers 404 (`ScreenSession.swift:119-124`), and throws [ScreenRefusal] for a refused call.
 */
internal interface ScreenHostCalls {
    suspend fun status(source: ScreenSource): ScreenStatus

    suspend fun observe(source: ScreenSource): ScreenObservation

    fun streamUrl(source: ScreenSource, ticket: String): String

    suspend fun acquire(source: ScreenSource, viewerId: String): ScreenLease

    suspend fun release(source: ScreenSource, viewerIds: List<String>): ScreenLease

    suspend fun releaseAny(source: ScreenSource): ScreenLease

    /**
     * Stops the screen. `force` is for one a person holds, which the host otherwise refuses
     * (`ScreenSession.swift:214-217`, `:797-814`). Answers once the desktop is down.
     */
    suspend fun stop(source: ScreenSource, force: Boolean)

    /**
     * Removes hermex-screen from this session's Profile: `plugins.manage` with `action: remove`
     * (`ScreenSession.swift:846-848`). This app's only Screen entry is Settings' Screen list,
     * iOS's Plugins page, which removes from the Profile it names (`PluginsView.swift:75`);
     * iOS's dashboard-wide `DELETE api/dashboard/agent-plugins/{name}` has no caller here.
     */
    suspend fun removePlugin()

    /** `GET /capabilities`, classified (`ScreenSession.swift:665-672`). */
    suspend fun pluginState(): ScreenPlugin.State

    suspend fun pluginVersion(): PushPluginVersion? = null

    suspend fun installedPluginVersion(): PushPluginVersion? = null

    suspend fun installPlugin(ref: String): Boolean = false

    suspend fun restartCanRestart(): Boolean = false

    /** The platform's JPEG decoder for Tight rectangles. */
    fun jpegDecoder(): RfbJpegDecoder

    /**
     * Starts this profile's Bot Desktop: `display.start` over the gateway
     * (`ScreenSession.swift:166-168`). Answers when the host says it's up; a refusal throws
     * [ScreenRefusal] carrying the host's own words.
     */
    suspend fun start(source: ScreenSource)

    /** Ends this session's gateway connection, if the implementation holds one. */
    fun close()
}

/**
 * What a refused `display.start` shows: iOS's `ScreenSession.start` checks for `5300` and shows
 * the host's message as a blocker, else "Couldn't show the screen" (`ScreenSession.swift:795-805`).
 */
private fun ScreenRefusal.startPhase(): ScreenSession.Phase {
    val message = failure.message?.trim()?.takeIf { it.isNotEmpty() }
    return if (failure.code == HermesCalls.ERROR_DISPLAY && message != null) {
        ScreenSession.Phase.Blocked(message)
    } else {
        ScreenSession.Phase.Failed
    }
}

/**
 * A `display.*` call the host refused, carried through coroutines. iOS's `ScreenCallFailure`
 * conforms to `Error` (`ScreenSession.swift:20-28`); S2 modelled it as a value, so this pairs the
 * value with the throw.
 */
internal class ScreenRefusal(val failure: ScreenCallFailure) :
    Exception(failure.message ?: "the host refused the call (${failure.code})")

/** Thrown by a pass that found a state rather than a stream. */
private class ScreenStreamEnd(val phase: ScreenSession.Phase) : Exception("the screen settled: $phase")

/** What a stream's end means for the next attempt. */
private sealed interface ScreenStreamOutcome {
    /** Nothing to retry: show this. */
    data class Settled(val phase: ScreenSession.Phase) : ScreenStreamOutcome

    /** Someone else took over. */
    data object Evicted : ScreenStreamOutcome

    /** The host's own timer ended this viewer's takeover. */
    data object HandedBack : ScreenStreamOutcome

    /** Open again with a new ticket. */
    data object Reopen : ScreenStreamOutcome

    /** Wait out the backoff, then open again. */
    data object Retry : ScreenStreamOutcome

    /** A host's capture failed. Retries like [Retry], until it keeps failing before a frame. */
    data object CaptureFailed : ScreenStreamOutcome
}

private fun outcomeOf(error: Throwable, source: ScreenSource): ScreenStreamOutcome = when (error) {
    is ScreenStreamEnd -> ScreenStreamOutcome.Settled(error.phase)
    is RfbStreamEnd.Closed -> when (error.code) {
        4000 -> ScreenStreamOutcome.Evicted
        4002 -> ScreenStreamOutcome.HandedBack
        4401 -> ScreenStreamOutcome.Reopen
        // A bot's screen stopped. A host's desktop has no such state: its capture failed, and the
        // next read usually says why.
        4001 -> if (source == ScreenSource.BotDesktop) {
            ScreenStreamOutcome.Settled(ScreenSession.Phase.Stopped)
        } else {
            ScreenStreamOutcome.CaptureFailed
        }

        1003 -> ScreenStreamOutcome.Settled(ScreenSession.Phase.Failed)
        else -> ScreenStreamOutcome.Retry
    }

    is RfbStreamEnd.Silent -> ScreenStreamOutcome.Retry
    is RfbFailure -> ScreenStreamOutcome.Settled(ScreenSession.Phase.Failed)
    is ScreenRefusal -> ScreenStreamOutcome.Settled(
        when {
            error.failure.isMethodMissing -> ScreenSession.Phase.Unavailable
            // 5300 with no refusal is a state: observe found no screen running.
            error.failure.isStateWithoutRefusal -> ScreenSession.Phase.Stopped
            else -> ScreenSession.Phase.Failed
        },
    )

    is IOException -> ScreenStreamOutcome.Retry
    // A sign-in the host refused or a socket it won't upgrade doesn't heal on its own.
    else -> ScreenStreamOutcome.Settled(ScreenSession.Phase.Failed)
}

/**
 * What a screen that isn't running shows. The host's blocker comes first: a sandbox missing its
 * desktop image reports that as well as the missing packages, and installing on the host wouldn't
 * fix it (`ScreenSession.swift:88-95`).
 */
private fun ScreenStatus.settledPhase(): ScreenSession.Phase = when {
    blocker != null -> ScreenSession.Phase.Blocked(blocker)
    !installed -> ScreenSession.Phase.NeedsPackages(installCommand)
    else -> ScreenSession.Phase.Stopped
}
