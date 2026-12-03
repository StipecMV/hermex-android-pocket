package com.uzairansar.hermex.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.uzairansar.hermex.core.model.HermesUpdateCheck
import com.uzairansar.hermex.core.model.HermesUpdateStart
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
)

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
            if (status?.running == true && _state.value.run == null && job == null) {
                setRun(HermesUpdateRun.Following(HermesUpdateMachine(status.receipt, status.pid, elapsed())))
                follow(readFirst = false)
                return@launch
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
        val started = viewModelScope.launch(start = CoroutineStart.LAZY) { startAndWatch(client) }
        job = started
        started.start()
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

    /** Reads what the machine asks for until it settles, on the model's schedule. */
    private suspend fun watch(client: HermesUpdateHost, readFirst: Boolean) {
        // The machine's own limits end the wait; this bounds the schedule for a zero cadence too.
        val watched = HermesUpdateMachine.CEILING + HermesUpdateMachine.SILENCE_LIMIT
        val reads = (watched.inWholeMilliseconds / maxOf(cadence.inWholeMilliseconds, 1L)).toInt() + 1
        var readNow = readFirst
        for (index in 0 until reads) {
            if (!readNow) delay(cadence)
            readNow = false
            val machine = (_state.value.run as? HermesUpdateRun.Following)?.machine ?: break
            val read = machine.nextRead ?: break
            val event = readEvent(read, client) ?: break
            machine.handle(event, elapsed())
            _state.update { it.copy(run = HermesUpdateRun.Following(machine)) }
            if (machine.isSettled) break
        }
        val finished = (_state.value.run as? HermesUpdateRun.Following)?.machine
        if (finished != null && !finished.isSettled) {
            finished.expire()
            _state.update { it.copy(run = HermesUpdateRun.Following(finished)) }
        }
        job = null
        _state.update { it.copy(isWorking = false) }
        val done = (finished?.state as? HermesUpdateMachine.State.Done)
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
}
