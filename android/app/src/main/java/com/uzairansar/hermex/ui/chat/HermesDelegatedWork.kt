package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
import com.uzairansar.hermex.data.transport.HostCallReply
import com.uzairansar.hermex.transport.HermesCalls
import com.uzairansar.hermex.transport.HermesMethod
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.floor
import java.util.Locale

/**
 * One live worker projected by the direct-Hermes gateway (iOS `HermesDelegatedWorker`,
 * `HermesDelegatedWork.swift:7-49`). The parser is intentionally tolerant: a future host may
 * add fields or omit presentation details, while `subagent_id` remains the minimum identity.
 */
data class HermesDelegatedWorker(
    val subagentId: String,
    val parentId: String? = null,
    val depth: Int = 0,
    val goal: String,
    val delegationId: String? = null,
    val model: String? = null,
    val startedAt: Double? = null,
    val status: String,
    val toolCount: Int? = null,
    val lastTool: String? = null,
) {
    data class Identity(
        val subagentId: String,
        val startedAt: Double? = null,
        val delegationId: String? = null,
    )

    val identity: Identity
        get() = Identity(subagentId = subagentId, startedAt = startedAt, delegationId = delegationId)

    /**
     * Ids may be reused across snapshots even though current hosts generate a fresh id per
     * spawn: destructive control also requires the generation-bearing timestamp.
     */
    val canInterrupt: Boolean get() = startedAt != null

    companion object {
        const val DEFAULT_GOAL = "Delegated worker"
        const val DEFAULT_STATUS = "Working"

        /** Null when `subagent_id` is absent, blank or not a string; unknown fields are ignored. */
        fun from(value: JsonObject): HermesDelegatedWorker? {
            val subagentId = value["subagent_id"].textValue()?.trim()?.takeIf { it.isNotEmpty() }
                ?: return null
            val parentId = value["parent_id"].textValue()?.takeIf { it.isNotEmpty() }
            val depth = (value["depth"].integerValue() ?: 0).coerceAtLeast(0)
            val rawGoal = value["goal"].textValue()?.trim().orEmpty()
            val rawStatus = value["status"].textValue()?.trim().orEmpty()
            val toolCount = value["tool_count"].integerValue()?.takeIf { it >= 0 }
            return HermesDelegatedWorker(
                subagentId = subagentId,
                parentId = parentId,
                depth = depth,
                goal = rawGoal.ifEmpty { DEFAULT_GOAL },
                delegationId = value["delegation_id"].textValue()?.takeIf { it.isNotEmpty() },
                model = value["model"].textValue()?.takeIf { it.isNotEmpty() },
                startedAt = value["started_at"].numberValue(),
                status = rawStatus.ifEmpty { DEFAULT_STATUS },
                toolCount = toolCount,
                lastTool = value["last_tool"].textValue()?.takeIf { it.isNotEmpty() },
            )
        }
    }
}

/**
 * One completed async delegation delivery as the transcript draws it (iOS
 * `HermesDelegationCompletion`, `HermesDelegatedWork.swift:52-115`, #566 S7).
 *
 * Only a row the host typed as `async_delegation_complete` is a completion: text that merely
 * mentions the marker stays an ordinary message. Counts are bounded so a host bug can't draw a
 * thousand-worker card, and a negative or non-finite duration reads as none.
 */
data class HermesDelegationCompletion(
    val id: String,
    val report: String,
    val delegationId: String?,
    val taskCount: Int,
    val completedCount: Int,
    val failedCount: Int,
    val durationSeconds: Double?,
) {
    val hasFailures: Boolean get() = failedCount > 0

    companion object {
        const val DISPLAY_KIND = "async_delegation_complete"
        const val MAXIMUM_DISPLAY_COUNT = 999

        fun from(message: ChatMessage): HermesDelegationCompletion? {
            if (message.displayKind != DISPLAY_KIND) return null
            val metadata = message.displayMetadata ?: JsonObject(emptyMap())
            val tasks = boundedCount(metadata["task_count"], fallback = 1)
            val failed = minOf(tasks, boundedCount(metadata["failed_count"], fallback = 0))
            val completed = minOf(
                maxOf(0, tasks - failed),
                boundedCount(metadata["completed_count"], fallback = maxOf(0, tasks - failed)),
            )
            val duration = metadata["duration_seconds"].numberValue()?.takeIf { it.isFinite() && it >= 0 }
            return HermesDelegationCompletion(
                id = message.id ?: message.messageId.orEmpty(),
                report = message.content.orEmpty(),
                delegationId = metadata["delegation_id"].textValue()?.trim()?.takeIf { it.isNotEmpty() },
                taskCount = tasks,
                completedCount = completed,
                failedCount = failed,
                durationSeconds = duration,
            )
        }

        private fun boundedCount(value: kotlinx.serialization.json.JsonElement?, fallback: Int): Int {
            val number = value.numberValue() ?: return fallback
            if (!number.isFinite() || floor(number) != number) return fallback
            if (number <= 0) return 0
            if (number >= MAXIMUM_DISPLAY_COUNT) return MAXIMUM_DISPLAY_COUNT
            return number.toInt()
        }
    }
}

/** One worker's opt-in output tail (iOS `HermesDelegatedTail`). */
data class HermesDelegatedTail(
    val worker: HermesDelegatedWorker.Identity,
    val available: Boolean,
    val text: String,
    val truncated: Boolean,
)

enum class HermesDelegatedWorkAvailability { Unknown, Supported, Unsupported }

/** The live delegated-work state of one Hermes chat (iOS `HermesDelegatedWork`'s properties). */
data class HermesDelegatedWorkState(
    val availability: HermesDelegatedWorkAvailability = HermesDelegatedWorkAvailability.Unknown,
    /** Bumped on every attach/disconnect so an open steer/interrupt dialog closes (#1871). */
    val attachSerial: Int = 0,
    val workers: List<HermesDelegatedWorker> = emptyList(),
    val omittedWorkerCount: Int = 0,
    val isRefreshing: Boolean = false,
    val loadingTail: HermesDelegatedWorker.Identity? = null,
    val tail: HermesDelegatedTail? = null,
    val interruptingWorker: HermesDelegatedWorker.Identity? = null,
    val interruptedWorker: HermesDelegatedWorker.Identity? = null,
    val steeringWorker: HermesDelegatedWorker.Identity? = null,
    val steeredWorker: HermesDelegatedWorker.Identity? = null,
    val errorMessage: String? = null,
) {
    /** Every live worker, the omitted included. */
    val activeCount: Int get() = workers.size + omittedWorkerCount
}

/**
 * Owns live delegated-work inspection for one Hermes chat's host attach (iOS
 * `HermesDelegatedWork`, `HermesDelegatedWork.swift:117-398`). It refreshes only on connect,
 * an explicit user action, or coalesced subagent lifecycle events, never on a timer; worker
 * tails are always opt-in reads.
 *
 * The controller is independent of Compose and Android: tests drive it with a scripted call
 * and a controlled scope, exactly like iOS's `HermesDelegatedWorkTests`.
 */
internal class HermesDelegatedWork(
    private val call: suspend (method: String, params: JsonObject) -> HostCallReply,
    private val scope: CoroutineScope,
) {
    data class Context(
        val runtime: String,
        val generation: Int,
    )

    data class InterruptAction(
        val context: Context,
        val worker: HermesDelegatedWorker.Identity,
    )

    /** A steer prepared on one attach; it never dispatches after a reconnect (#1871). */
    data class SteerAction(
        val context: Context,
        val worker: HermesDelegatedWorker.Identity,
        val serial: Int = 0,
    )

    private class CallFailure(
        val reply: HostCallReply,
        val unsupported: Boolean = false,
    ) : Exception()

    private val _state = MutableStateFlow(HermesDelegatedWorkState())
    val state: StateFlow<HermesDelegatedWorkState> = _state.asStateFlow()

    private var context: Context? = null
    private var listRequestId = 0L
    private var tailRequestId = 0L
    private var eventRefreshTask: Job? = null
    private var eventRefreshPending = false
    private var attachSerial = 0

    suspend fun connect(next: Context) {
        disconnect()
        context = next
        refresh()
    }

    fun disconnect() {
        context = null
        attachSerial += 1
        listRequestId += 1
        tailRequestId += 1
        eventRefreshTask?.cancel()
        eventRefreshTask = null
        eventRefreshPending = false
        _state.value = HermesDelegatedWorkState(attachSerial = attachSerial)
    }

    suspend fun refresh() {
        val owner = context ?: return
        val requestId = ++listRequestId
        _state.update { it.copy(isRefreshing = true) }
        val reply = try {
            fetchWorkers(owner)
        } catch (error: CallFailure) {
            if (!finishRefresh(requestId, owner)) return
            if (error.unsupported || isUnsupported(error.reply)) {
                applyUnsupported()
            } else {
                _state.update { it.copy(errorMessage = messageFor(error.reply)) }
            }
            return
        } catch (error: CancellationException) {
            throw error
        }
        if (!finishRefresh(requestId, owner)) return
        install(reply)
        _state.update { it.copy(availability = HermesDelegatedWorkAvailability.Supported, errorMessage = null) }
    }

    /**
     * Coalesces the finite lifecycle/tool events that can change the roster. Token and reasoning
     * deltas do not call this and never cause list polling.
     */
    fun noteSubagentEvent() {
        if (context == null) return
        eventRefreshPending = true
        if (eventRefreshTask?.isActive == true) return
        eventRefreshTask = scope.launch {
            try {
                delay(EVENT_REFRESH_DEBOUNCE_MILLIS)
                while (eventRefreshPending && isActive) {
                    eventRefreshPending = false
                    refresh()
                    if (eventRefreshPending) delay(EVENT_REFRESH_DEBOUNCE_MILLIS)
                }
            } catch (error: CancellationException) {
                throw error
            } finally {
                if (isActive) eventRefreshTask = null
            }
        }
    }

    suspend fun loadTail(worker: HermesDelegatedWorker) {
        val owner = context ?: return
        if (current(worker.identity) == null) return
        val requestId = ++tailRequestId
        _state.update { it.copy(loadingTail = worker.identity, tail = null, errorMessage = null) }
        val reply = callSafely(
            HermesMethod.SubagentTail,
            HermesCalls.subagentTail(owner.runtime, worker.subagentId),
        )
        if (context != owner || tailRequestId != requestId || current(worker.identity) == null) return
        if (reply !is HostCallReply.Replied) {
            _state.update { it.copy(loadingTail = null, errorMessage = messageFor(reply)) }
            return
        }
        val result = reply.result
        val subagentId = result["subagent_id"].textValue()
        val available = result["available"].flagValue()
        val text = result["text"].textValue()
        val hostTruncated = result["truncated"].flagValue()
        if (subagentId != worker.subagentId || available == null || text == null || hostTruncated == null) {
            _state.update { it.copy(loadingTail = null, errorMessage = UNSUPPORTED_MESSAGE) }
            return
        }
        val bounded = boundedTail(text)
        _state.update {
            it.copy(
                loadingTail = null,
                tail = HermesDelegatedTail(
                    worker = worker.identity,
                    available = available,
                    text = if (available) bounded.text else "",
                    truncated = available && (hostTruncated || bounded.wasTruncated),
                ),
            )
        }
    }

    fun hideTail() {
        tailRequestId += 1
        _state.update { it.copy(loadingTail = null, tail = null) }
    }

    fun prepareInterrupt(worker: HermesDelegatedWorker): InterruptAction? {
        val owner = context ?: return null
        if (!worker.canInterrupt) return null
        if (_state.value.interruptingWorker != null) return null
        if (current(worker.identity) == null) return null
        return InterruptAction(context = owner, worker = worker.identity)
    }

    /**
     * Re-lists immediately before the destructive call. This rejects a worker that completed
     * during confirmation and an id that has since been reused. The gateway then resolves the
     * authorized live record at dispatch time.
     */
    suspend fun interrupt(action: InterruptAction) {
        if (!owns(action.context)) return
        if (current(action.worker) == null) return
        if (_state.value.interruptingWorker != null) return
        _state.update {
            it.copy(interruptingWorker = action.worker, interruptedWorker = null, errorMessage = null)
        }
        val fresh = try {
            fetchWorkers(action.context)
        } catch (error: CallFailure) {
            if (!owns(action.context) || _state.value.interruptingWorker != action.worker) return
            val message = if (error.unsupported || isUnsupported(error.reply)) {
                UNSUPPORTED_MESSAGE
            } else {
                messageFor(error.reply)
            }
            _state.update { it.copy(interruptingWorker = null, errorMessage = message) }
            return
        } catch (error: CancellationException) {
            throw error
        }
        if (!owns(action.context)) return
        install(fresh)
        if (current(action.worker) == null) {
            _state.update { it.copy(interruptingWorker = null, errorMessage = NO_LONGER_ACTIVE_MESSAGE) }
            return
        }
        val reply = callSafely(
            HermesMethod.SubagentInterrupt,
            HermesCalls.subagentInterrupt(action.context.runtime, action.worker.subagentId),
        )
        if (!owns(action.context) || _state.value.interruptingWorker != action.worker) return
        if (reply !is HostCallReply.Replied) {
            _state.update { it.copy(interruptingWorker = null, errorMessage = messageFor(reply)) }
            return
        }
        val result = reply.result
        val subagentId = result["subagent_id"].textValue()
        val found = result["found"].flagValue()
        if (subagentId != action.worker.subagentId || found == null) {
            _state.update { it.copy(interruptingWorker = null, errorMessage = UNSUPPORTED_MESSAGE) }
            return
        }
        _state.update { it.copy(interruptingWorker = null) }
        if (found) {
            _state.update { it.copy(interruptedWorker = action.worker) }
        } else {
            refresh()
            if (!owns(action.context)) return
            _state.update { it.copy(errorMessage = NO_LONGER_ACTIVE_MESSAGE) }
        }
    }

    fun prepareSteer(worker: HermesDelegatedWorker): SteerAction? {
        val owner = context ?: return null
        val current = _state.value
        if (!worker.canInterrupt) return null
        if (current.steeringWorker != null || current.interruptingWorker != null) return null
        if (current.interruptedWorker == worker.identity) return null
        if (current(worker.identity) == null) return null
        return SteerAction(context = owner, worker = worker.identity, serial = attachSerial)
    }

    /**
     * Sends one mid-flight instruction to an active worker (iOS `HermesDelegatedWork.steer`,
     * #1871). A `queued` reply marks the worker steered; `rejected` or any other answer
     * reports the host's refusal without claiming success.
     */
    suspend fun steer(action: SteerAction, text: String): Boolean {
        val trimmed = text.trim()
        val identity = action.worker
        val currentState = _state.value
        if (!owns(action.context) || action.serial != attachSerial) return false
        if (trimmed.isEmpty() || currentState.steeringWorker != null) return false
        if (current(identity) == null) {
            _state.update { it.copy(errorMessage = NO_LONGER_ACTIVE_MESSAGE) }
            return false
        }
        _state.update { it.copy(steeringWorker = identity, steeredWorker = null, errorMessage = null) }
        val reply = callSafely(
            HermesMethod.SubagentSteer,
            HermesCalls.subagentSteer(action.context.runtime, identity.subagentId, trimmed),
        )
        if (!owns(action.context) || action.serial != attachSerial) return false
        if (_state.value.steeringWorker != identity) return false
        if (reply !is HostCallReply.Replied) {
            _state.update { it.copy(steeringWorker = null, errorMessage = messageFor(reply)) }
            return false
        }
        val result = reply.result
        val subagentId = result["subagent_id"].textValue()
        val status = result["status"].textValue()
        _state.update { it.copy(steeringWorker = null) }
        return when (if (subagentId == identity.subagentId) status else null) {
            "queued" -> {
                _state.update { it.copy(steeredWorker = identity) }
                true
            }
            "rejected" -> {
                _state.update { it.copy(errorMessage = STEERING_REJECTED_MESSAGE) }
                false
            }
            else -> {
                _state.update { it.copy(errorMessage = TRANSPORT_MESSAGE) }
                false
            }
        }
    }

    private suspend fun fetchWorkers(owner: Context): List<HermesDelegatedWorker> {
        if (!owns(owner)) throw CallFailure(HostCallReply.Uncertain, unsupported = true)
        val reply = callSafely(HermesMethod.SubagentList, HermesCalls.subagentList(owner.runtime))
        if (reply !is HostCallReply.Replied) throw CallFailure(reply)
        val rows = reply.result["subagents"] as? JsonArray ?: throw CallFailure(reply, unsupported = true)
        return rows.mapNotNull { row -> (row as? JsonObject)?.let(HermesDelegatedWorker::from) }
    }

    private suspend fun callSafely(method: String, params: JsonObject): HostCallReply = try {
        call(method, params)
    } catch (error: CancellationException) {
        throw error
    } catch (_: Throwable) {
        HostCallReply.Uncertain
    }

    private fun install(received: List<HermesDelegatedWorker>) {
        val bounded = received.take(MAXIMUM_WORKERS)
        val ordered = hierarchyOrder(bounded)
        val omitted = (received.size - bounded.size).coerceAtLeast(0)
        _state.update { current ->
            val identities = ordered.map { it.identity }.toSet()
            current.copy(
                workers = ordered,
                omittedWorkerCount = omitted,
                tail = current.tail?.takeIf { it.worker in identities },
                loadingTail = current.loadingTail?.takeIf { it in identities },
                interruptedWorker = current.interruptedWorker?.takeIf { it in identities },
                steeringWorker = current.steeringWorker?.takeIf { it in identities },
                steeredWorker = current.steeredWorker?.takeIf { it in identities },
            )
        }
    }

    private fun applyUnsupported() {
        _state.update {
            it.copy(
                availability = HermesDelegatedWorkAvailability.Unsupported,
                workers = emptyList(),
                omittedWorkerCount = 0,
                tail = null,
                errorMessage = null,
                isRefreshing = false,
            )
        }
    }

    private fun current(identity: HermesDelegatedWorker.Identity): HermesDelegatedWorker? =
        _state.value.workers.firstOrNull { it.identity == identity }

    private fun owns(owner: Context): Boolean = context == owner

    /** Ends the newest refresh and says whether its result may be applied. */
    private fun finishRefresh(requestId: Long, owner: Context): Boolean {
        if (context != owner || listRequestId != requestId) return false
        _state.update { it.copy(isRefreshing = false) }
        return true
    }

    companion object {
        const val MAXIMUM_WORKERS = 64
        const val MAXIMUM_TAIL_BYTES = 16 * 1024
        private const val EVENT_REFRESH_DEBOUNCE_MILLIS = 200L

        const val OWNERSHIP_MESSAGE =
            "This Hermes connection no longer owns these workers. Reconnect to inspect them."
        const val UNSUPPORTED_MESSAGE = "This Hermes host does not support delegated-work inspection."
        const val TRANSPORT_MESSAGE = "The result is unknown. Reconnect and refresh before acting again."
        const val NO_LONGER_ACTIVE_MESSAGE = "This worker is no longer active."
        const val STEERING_REJECTED_MESSAGE = "This worker is no longer taking steering."
        const val FALLBACK_MESSAGE = "Delegated work could not be refreshed."
        const val CONNECTION_LOST_MESSAGE =
            "Connection lost. The bot may still be working. Reconnect to check its current conversation."

        fun isUnsupported(reply: HostCallReply): Boolean =
            reply is HostCallReply.Refused && reply.code == HermesCalls.ERROR_METHOD_NOT_FOUND

        fun messageFor(reply: HostCallReply): String = when {
            reply is HostCallReply.Refused && reply.code == 4001 -> OWNERSHIP_MESSAGE
            isUnsupported(reply) -> UNSUPPORTED_MESSAGE
            reply is HostCallReply.Uncertain -> TRANSPORT_MESSAGE
            reply is HostCallReply.Refused -> reply.detail?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { detail -> detail }
                ?: CONNECTION_LOST_MESSAGE
            else -> FALLBACK_MESSAGE
        }

        fun hierarchyOrder(workers: List<HermesDelegatedWorker>): List<HermesDelegatedWorker> {
            val ids = workers.map { it.subagentId }.toSet()
            val roots = workers.filter { it.parentId == null || it.parentId !in ids }
            val result = mutableListOf<HermesDelegatedWorker>()
            val visited = mutableSetOf<HermesDelegatedWorker.Identity>()
            fun append(worker: HermesDelegatedWorker) {
                if (!visited.add(worker.identity)) return
                result += worker
                for (child in workers) {
                    if (child.parentId == worker.subagentId) append(child)
                }
            }
            roots.forEach(::append)
            workers.forEach(::append)
            return result
        }

        fun boundedTail(text: String): BoundedTail {
            val bytes = text.toByteArray(Charsets.UTF_8)
            if (bytes.size <= MAXIMUM_TAIL_BYTES) return BoundedTail(text, false)
            val suffix = bytes.copyOfRange(bytes.size - MAXIMUM_TAIL_BYTES, bytes.size)
            return BoundedTail(String(suffix, Charsets.UTF_8), true)
        }
    }

    internal data class BoundedTail(val text: String, val wasTruncated: Boolean)
}

/** Uppercased status as the worker rows show it in the user's locale. */
internal fun HermesDelegatedWorker.statusLabel(locale: Locale = Locale.getDefault()): String =
    status.uppercase(locale)

private fun kotlinx.serialization.json.JsonElement?.textValue(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (!primitive.isString) return null
    return primitive.contentOrNull
}

private fun kotlinx.serialization.json.JsonElement?.numberValue(): Double? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive.isString) return null
    return primitive.doubleOrNull
}

private fun kotlinx.serialization.json.JsonElement?.integerValue(): Int? {
    val value = numberValue() ?: return null
    if (!value.isFinite() || value != floor(value)) return null
    if (value < Int.MIN_VALUE || value > Int.MAX_VALUE) return null
    return value.toInt()
}

private fun kotlinx.serialization.json.JsonElement?.flagValue(): Boolean? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive.isString) return null
    return primitive.booleanOrNull
}
