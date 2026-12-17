package com.uzairansar.hermex.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.uzairansar.hermex.core.model.HermesUpdateCheck
import com.uzairansar.hermex.core.model.HermesUpdateStart
import com.uzairansar.hermex.core.model.HermesUpdateWait
import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.HermesUpdateHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** A failed request in words for the card, resolved to copy by the callout. */
sealed interface HermesUpdateFailure {
    /** The host refused the step with this status (iOS `BotFailure.rejected`). */
    data class Refused(val statusCode: Int) : HermesUpdateFailure

    /** What the connection advice says about the hop that failed. */
    data class Detail(val message: String?) : HermesUpdateFailure

    /** iOS "Connect to this Hermes host first.". */
    data object NotConnected : HermesUpdateFailure
}

/** The host's answer to its update check, or why it couldn't answer. */
sealed interface HermesUpdateCheckState {
    data class Answered(val check: HermesUpdateCheck, val checkedAtEpochMillis: Long) : HermesUpdateCheckState

    data class Failed(val failure: HermesUpdateFailure) : HermesUpdateCheckState
}

/** The update started from this phone (iOS `HermesUpdateModel.Run`). */
sealed interface HermesUpdateRun {
    /** Reading the host's latest receipt, then asking it to start. */
    data object Starting : HermesUpdateRun

    /** The host can't update this install in place. */
    data class Refused(val message: String?, val command: String?) : HermesUpdateRun

    /** The host never took the update. */
    data class CouldNotStart(val failure: HermesUpdateFailure) : HermesUpdateRun

    data class Following(val machine: HermesUpdateMachine) : HermesUpdateRun
}

/** Which wait request the sheet is sending (#1910, iOS `HermesUpdateModel.WaitRequest`). */
enum class HermesUpdateWaitRequest { Cancel, Force }

data class HermesUpdateUiState(
    val check: HermesUpdateCheckState? = null,
    val isChecking: Boolean = false,
    /** Whether a request for the update is running (iOS `isWorking`). */
    val isWorking: Boolean = false,
    val run: HermesUpdateRun? = null,
    /**
     * Bumped on every run change: [HermesUpdateMachine] is followed in place, so a new run value
     * would compare equal to the one before it and the screen would miss the answer.
     */
    val runRevision: Long = 0,
    /** Whether this host's status carries `waiting_for_idle` (#1910, iOS `waitsForWork`). */
    val waitsForWork: Boolean = false,
    /** The Cancel or Force in flight on the waiting run, null when none. */
    val waitRequest: HermesUpdateWaitRequest? = null,
    /** Why the last Cancel or Force was refused; the sheet shows it in orange. */
    val waitFailure: HermesUpdateText? = null,
) {
    /** The waiting run's work, when this run is paused for running work. */
    val wait: HermesUpdateWait?
        get() = ((run as? HermesUpdateRun.Following)?.machine?.state as? HermesUpdateMachine.State.Waiting)?.wait
}

/**
 * Settings' update standing for one Hermes server (#211): the host's update check, and an update
 * started from this phone, followed through the dashboard's restart. Ported from iOS
 * `Features/Settings/HermesUpdateMachine.swift:232-481`; the screen creates one per server, so
 * an update started here stops being followed when the screen leaves, and the next visit reads
 * the host's check again.
 */
class HermesUpdateViewModel(
    /** Null when the screen has no connection for this server: the card then shows nothing. */
    private val host: HermesUpdateHost?,
    private val cadence: Duration = 3.seconds,
    /** Monotonic, in any unit: the model subtracts the value it started at. */
    private val clock: () -> Duration = { (System.nanoTime() / 1_000_000L).milliseconds },
    private val wallClock: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {
    private val _state = MutableStateFlow(HermesUpdateUiState())
    val state: StateFlow<HermesUpdateUiState> = _state.asStateFlow()

    private val origin: Duration = clock()
    private var job: Job? = null
    private var checkGeneration = 0

    /**
     * Told the release an update installed, so the saved server version follows it (iOS
     * `HermesUpdateModel.onUpdated`).
     */
    var onUpdated: ((String) -> Unit)? = null

    private fun elapsed(): Duration = clock() - origin

    /** Changes the run and bumps [HermesUpdateUiState.runRevision] so the screen sees it. */
    private fun setRun(run: HermesUpdateRun?, isWorking: Boolean = _state.value.isWorking) {
        _state.update { it.copy(run = run, isWorking = isWorking, runRevision = it.runRevision + 1) }
    }

    /**
     * Settings appeared on this server: follows an update this screen stopped following, or one
     * the host reports running (started before a relaunch, or from another client), else reads
     * the host's check, which it caches for 24 hours.
     */
    fun appear() {
        val following = _state.value.run as? HermesUpdateRun.Following
        if (following != null) {
            if (job == null && !following.machine.isSettled) follow(readFirst = true)
            return
        }
        val client = host ?: return
        if (_state.value.run != null || job != null) return
        viewModelScope.launch {
            val status = try {
                client.status()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                null
            }
            if (status != null) {
                _state.update { it.copy(waitsForWork = status.wait != null) }
                if (status.running && _state.value.run == null && job == null) {
                    val machine = HermesUpdateMachine(status.receipt, status.pid, elapsed())
                    machine.handle(HermesUpdateMachine.Event.Status(status), elapsed())
                    setRun(HermesUpdateRun.Following(machine))
                    _state.update { it.copy(waitFailure = null) }
                    follow(readFirst = false)
                    return@launch
                }
            }
            if (_state.value.run == null && job == null) refresh(force = false, client)
        }
    }

    /**
     * Settings closed: an update that finished stops showing, so the next visit reads the host's
     * check again. One still running, or waiting on the host, stays (its [Job] keeps running).
     */
    fun leaveSettings() {
        if (job != null) return
        val clear = when (val run = _state.value.run) {
            is HermesUpdateRun.Following -> when (run.machine.state) {
                is HermesUpdateMachine.State.Done,
                is HermesUpdateMachine.State.Partial,
                is HermesUpdateMachine.State.Failed,
                HermesUpdateMachine.State.Cancelled,
                -> true
                else -> false
            }
            is HermesUpdateRun.Refused, is HermesUpdateRun.CouldNotStart -> true
            else -> false
        }
        if (clear) setRun(null)
    }

    /** "Check" and a partial update's "Check again": asks the host to look again now. */
    fun checkNow() {
        if (job != null) return
        val run = _state.value.run
        if (run is HermesUpdateRun.Following && !run.machine.isSettled) return
        val client = host ?: return
        setRun(null)
        viewModelScope.launch { refresh(force = true, client) }
    }

    /**
     * The confirmed Update: one `POST /api/hermes/update`, then the host is followed through
     * its restart.
     */
    fun apply() {
        if (job != null) return
        val run = _state.value.run
        if (run is HermesUpdateRun.Following && !run.machine.isSettled) return
        val client = host
        if (client == null) {
            setRun(HermesUpdateRun.CouldNotStart(HermesUpdateFailure.NotConnected))
            return
        }
        setRun(HermesUpdateRun.Starting, isWorking = true)
        _state.update { it.copy(waitFailure = null) }
        val started = viewModelScope.launch(start = CoroutineStart.LAZY) { startAndWatch(client) }
        job = started
        started.start()
    }

    /** Cancel the waiting update (#1910): the host ends it, staying Cancelling until it says so. */
    fun cancelUpdate() {
        send(HermesUpdateWaitRequest.Cancel)
    }

    /** Force the waiting update to run now (#1910), after the sheet's confirmation. */
    fun forceUpdate() {
        send(HermesUpdateWaitRequest.Force)
    }

    private fun send(request: HermesUpdateWaitRequest) {
        val snapshot = _state.value
        if (snapshot.waitRequest != null) return
        val wait = snapshot.wait ?: return
        if (request == HermesUpdateWaitRequest.Cancel && !wait.canCancel) return
        val client = host ?: return
        _state.update { it.copy(waitRequest = request, waitFailure = null) }
        viewModelScope.launch {
            var accepted = false
            var failure: HermesUpdateText? = null
            try {
                when (request) {
                    HermesUpdateWaitRequest.Cancel -> {
                        client.cancel(wait.actionID)
                        accepted = true
                    }
                    HermesUpdateWaitRequest.Force -> {
                        if (!client.force(wait.actionID)) {
                            failure = HermesUpdateText("Hermes couldn’t force this update.")
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: ApiError.Http) {
                when {
                    error.statusCode == 409 && request == HermesUpdateWaitRequest.Cancel ->
                        failure = HermesUpdateText("Couldn’t cancel: the update has already started changing files.")
                    // A refused Force (409) stays quiet: the update has already moved on.
                    error.statusCode == 409 -> Unit
                    else -> failure = waitFailureText(error)
                }
            } catch (error: Throwable) {
                failure = waitFailureText(error)
            }
            sent(accepted = accepted, failure = failure, actionID = wait.actionID)
        }
    }

    private fun sent(accepted: Boolean, failure: HermesUpdateText?, actionID: String?) {
        val snapshot = _state.value
        val following = snapshot.run as? HermesUpdateRun.Following
        if (following == null || actionID == null || following.machine.actionID != actionID) {
            _state.update { it.copy(waitRequest = null) }
            return
        }
        val cleared = snapshot.copy(waitRequest = null, waitFailure = failure)
        if (!accepted) {
            _state.value = cleared
            return
        }
        following.machine.cancelRequested()
        _state.value = cleared.copy(
            run = HermesUpdateRun.Following(following.machine),
            runRevision = cleared.runRevision + 1,
        )
    }

    /**
     * "Check again" on an update that ended without an outcome: one read now, then the usual
     * wait while the host answers.
     */
    fun checkAgain() {
        if (job != null) return
        val run = _state.value.run as? HermesUpdateRun.Following ?: return
        run.machine.checkAgain()
        if (run.machine.isSettled) return
        setRun(HermesUpdateRun.Following(run.machine))
        follow(readFirst = true)
    }

    private suspend fun refresh(force: Boolean, client: HermesUpdateHost) {
        checkGeneration += 1
        val generation = checkGeneration
        _state.update { it.copy(isChecking = true) }
        val answer: HermesUpdateCheckState? = try {
            HermesUpdateCheckState.Answered(client.check(force), wallClock())
        } catch (error: ApiError.Http) {
            // A host without the route has no updates to offer (iOS `rejected(404)`).
            if (error.statusCode == 404) null else HermesUpdateCheckState.Failed(failureFor(error))
        } catch (error: CancellationException) {
            _state.update { it.copy(isChecking = false) }
            throw error
        } catch (error: Throwable) {
            HermesUpdateCheckState.Failed(failureFor(error))
        }
        if (generation != checkGeneration) return
        _state.update { it.copy(check = answer, isChecking = false) }
    }

    private suspend fun startAndWatch(client: HermesUpdateHost) {
        try {
            // The receipt the host holds now is an earlier run's; this run's replaces it when it ends.
            val baseline = try {
                client.status().receipt
            } catch (error: ApiError.Http) {
                if (error.statusCode == 404) client.receipt() else throw error
            }
            val reply = try {
                client.start()
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                // A request that fails without the host's answer may still have started the
                // update before its reply was lost; a run the host then reports is followed.
                val status = try {
                    client.status()
                } catch (statusError: CancellationException) {
                    throw statusError
                } catch (_: Throwable) {
                    null
                }
                val alreadyStarted = status != null &&
                    (status.running || (status.receipt != null && status.receipt != baseline))
                if (!alreadyStarted) throw error
                HermesUpdateStart.Started(pid = status.pid)
            }
            when (reply) {
                is HermesUpdateStart.Started -> _state.update {
                    it.copy(run = HermesUpdateRun.Following(HermesUpdateMachine(baseline, reply.pid, elapsed())))
                }
                is HermesUpdateStart.Refused -> {
                    _state.update { it.copy(run = HermesUpdateRun.Refused(reply.message, reply.hostCommand), isWorking = false) }
                    job = null
                    return
                }
            }
        } catch (error: CancellationException) {
            _state.update { it.copy(isWorking = false) }
            job = null
            throw error
        } catch (error: Throwable) {
            _state.update { it.copy(run = HermesUpdateRun.CouldNotStart(failureFor(error)), isWorking = false) }
            job = null
            return
        }
        watch(client, readFirst = false)
    }

    private fun follow(readFirst: Boolean) {
        val client = host ?: return
        _state.update { it.copy(isWorking = true) }
        val started = viewModelScope.launch(start = CoroutineStart.LAZY) { watch(client, readFirst) }
        job = started
        started.start()
    }

    /** Reads what the machine asks for until it settles, on the model's schedule (#1910). */
    private suspend fun watch(client: HermesUpdateHost, readFirst: Boolean) {
        var delayNow = if (readFirst) Duration.ZERO else cadence
        while (true) {
            val machine = (_state.value.run as? HermesUpdateRun.Following)?.machine ?: break
            val read = machine.nextRead ?: break
            if (delayNow > Duration.ZERO) delay(delayNow)
            delayNow = cadence
            val event = readEvent(read, client) ?: break
            val current = (_state.value.run as? HermesUpdateRun.Following)?.machine ?: continue
            if (current !== machine) continue
            var target = machine
            if (event is HermesUpdateMachine.Event.Status) {
                val followed = machine.actionID
                val shown = event.status.wait?.actionID
                if (followed != null && shown != null && shown != followed) {
                    target = HermesUpdateMachine(
                        baseline = event.status.receipt,
                        pid = event.status.pid,
                        at = elapsed(),
                    )
                    _state.update {
                        it.copy(
                            run = HermesUpdateRun.Following(target),
                            waitFailure = null,
                            runRevision = it.runRevision + 1,
                        )
                    }
                }
            }
            target.handle(event, elapsed())
            _state.update { it.copy(run = HermesUpdateRun.Following(target)) }
        }
        job = null
        _state.update { it.copy(isWorking = false) }
        val finished = (_state.value.run as? HermesUpdateRun.Following)?.machine
        val done = finished?.state as? HermesUpdateMachine.State.Done
        done?.version?.let { installed -> onUpdated?.invoke(installed) }
    }

    /** One read as the machine's event; null once the connection stopped answering this run. */
    private suspend fun readEvent(
        read: HermesUpdateMachine.Read,
        client: HermesUpdateHost,
    ): HermesUpdateMachine.Event? = try {
        when (read) {
            HermesUpdateMachine.Read.Status -> HermesUpdateMachine.Event.Status(client.status())
            HermesUpdateMachine.Read.Receipt -> HermesUpdateMachine.Event.Receipt(client.receipt())
            HermesUpdateMachine.Read.Health -> HermesUpdateMachine.Event.Health(client.health())
        }
    } catch (error: ApiError.Http) {
        if (error.statusCode == 404 && read == HermesUpdateMachine.Read.Status) {
            HermesUpdateMachine.Event.StatusMissing
        } else {
            HermesUpdateMachine.Event.Unreachable
        }
    } catch (_: CancellationException) {
        null
    } catch (_: Throwable) {
        HermesUpdateMachine.Event.Unreachable
    }

    private fun failureFor(error: Throwable): HermesUpdateFailure =
        if (error is ApiError.Http && error.statusCode in 404 until 502 && error.statusCode != 429) {
            HermesUpdateFailure.Refused(error.statusCode)
        } else {
            HermesUpdateFailure.Detail(error.message)
        }

    /** A failed wait request in the callout's catalog-key form, localized when drawn. */
    private fun waitFailureText(error: Throwable): HermesUpdateText = when (val failure = failureFor(error)) {
        is HermesUpdateFailure.Refused -> HermesUpdateText(
            "This Hermes host refused the step (HTTP %lld). Check the host’s logs, then try again.",
            listOf(failure.statusCode),
        )
        is HermesUpdateFailure.Detail -> failure.message?.let(::HermesUpdateText) ?: HermesUpdateText("Update failed")
        HermesUpdateFailure.NotConnected -> HermesUpdateText("Connect to this Hermes host first.")
    }
}
