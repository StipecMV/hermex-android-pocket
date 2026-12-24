package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesCalls
import com.uzairansar.hermex.transport.HermesEvent
import com.uzairansar.hermex.transport.HermesEventParser
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesNetworkPath
import com.uzairansar.hermex.transport.HermesReconnectPolicy
import com.uzairansar.hermex.transport.HermesReplayWindow
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesSubscriptionRegistry
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * One chat's hold on the host socket: attach, stream, detach — the chat half of
 * `HermesGateway` + `BotClient` in Hermex iOS 2.2.0, with the socket itself left to
 * [ChatHostTransport].
 *
 * The sequence is iOS's:
 *  1. `open` starts the socket and waits. Nothing is written before `gateway.ready`, because
 *     `HermesSocketClient.send` refuses a call in that state and a chat call must never
 *     overtake `client.capabilities`.
 *  2. On `Ready`, `session.resume` goes out with the profile, the session, `source: gui` and
 *     `close_on_disconnect: false` (dropped entirely on a canonical host, whose sessions
 *     outlive the socket). `omit_messages` is the caller's call: the chat sets it when its
 *     local transcript already covers the session.
 *  3. A canonical reply names the session the host reached and a `subscription_id`; that id
 *     is what a later `session.detach` carries, and only the last holder of a session may
 *     detach it (iOS `HermesCanonicalSubscriptions`).
 *  4. Every event frame is parsed and offered on [events], dropping anything a rebuild
 *     replayed (iOS `deltasInRebuild` / `last_seen`).
 *  5. `close` sends the detach first, then closes the socket: a lost detach is recovered by
 *     the host when the socket ends, the other order would lose the subscription id.
 *
 * A socket that drops while a session is held is reopened with `HermesReconnectPolicy`'s
 * backoff, and the resume is written again once the replacement is ready. A drop the caller
 * caused (a `close`, a switch to another session) is never retried.
 *
 * Threading: the transport reports on its own threads, so every field below is read and
 * written under [lock]; the flows are safe to emit into from any thread.
 */
class HostChatSession(
    private val transport: ChatHostTransport,
    private val scope: CoroutineScope,
    private val retryDelay: suspend (Long) -> Unit = { delay(it) },
    private val maximumAttempts: Int = HermesReconnectPolicy.MAX_ATTEMPTS,
    /**
     * The device's network path, when the platform can report it (iOS `NetworkPathSnapshot`).
     * A path change probes the open socket instead of waiting for the heartbeat (#1372, #158).
     */
    private val networkPaths: Flow<HermesNetworkPath> = emptyFlow(),
    /** A live socket dropped under this session, so the host's socket shape is re-read next dial (#1931). */
    private val onSocketDropped: () -> Unit = {},
) : ChatHostTransport.Listener {

    private data class Target(val profile: String, val sessionId: String, val omitMessages: Boolean)

    private val lock = Any()

    /** Heartbeat + silence probe + network-change probe for the socket this session holds. */
    private val liveness = ChatHostLiveness(transport, scope)
    private var networkJob: Job? = null

    private var target: Target? = null
    private var attached = false
    private var closing = false
    private var canonical = false
    private var attempts = 1
    private var opening: CompletableDeferred<HostSessionOpenResult>? = null
    private var reconnectScheduled = false

    /**
     * The socket ended for a reason a reconnect would only repeat (iOS
     * `BotFailure.gatewayUnavailable`): reported without scheduling the reconnect policy, until
     * the next [open].
     */
    private var terminalFailure = false

    private val replay = HermesReplayWindow()
    private val subscriptions = HermesSubscriptionRegistry()

    private val _state = MutableStateFlow<HostSessionState>(HostSessionState.Idle)
    val state: StateFlow<HostSessionState> = _state.asStateFlow()

    /**
     * The last `session.resume` reply's `result`, for the chat that asked for it: its `inflight`
     * is the failure the host still retains, so a reattach rebuilds the outcome row the live
     * `message.complete` drew (iOS `HermesChatActivity.readSnapshot`, `:268-281`). Written on
     * every resume, including a reconnect's, and cleared when the session closes.
     */
    private val _snapshot = MutableStateFlow<HostSessionSnapshot?>(null)
    val snapshot: StateFlow<HostSessionSnapshot?> = _snapshot.asStateFlow()

    private val _events = MutableSharedFlow<HermesEvent>(
        extraBufferCapacity = EVENT_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Every host event of the held session, in arrival order and without replayed duplicates. */
    val events: SharedFlow<HermesEvent> = _events.asSharedFlow()

    /**
     * Each accepted `session.resume`'s snapshot (iOS `conversationDidReadSnapshot`): the live
     * state the host answers an attach with, `pending` included. Emitted once per attach and
     * once per reconnect, so a chat that was killed still reads what the host holds for it
     * (#235). A snapshot is not a transcript event, hence its own flow.
     */
    private val _attachSnapshots = MutableSharedFlow<JsonObject>(
        extraBufferCapacity = EVENT_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val attachSnapshots: SharedFlow<JsonObject> = _attachSnapshots.asSharedFlow()

    /**
     * Every server→client request of the held session (`sudo`, `secret`, `approval`,
     * `clarify`, a Desktop task), in arrival order. iOS forwards them from `consume` before its
     * call bookkeeping (`HermesGateway.swift:498-502`); here they take their own flow so an
     * event's replay window never sees them. A request for another session still arrives: the
     * chat classifies it (`BotServerRequest`) and drops the mismatch, which is where iOS's
     * `session_id` check lives (`ChatViewModel.applyHostServerRequest`).
     */
    private val _serverRequests = MutableSharedFlow<HermesServerFrame.ServerRequest>(
        extraBufferCapacity = EVENT_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val serverRequests: SharedFlow<HermesServerFrame.ServerRequest> = _serverRequests.asSharedFlow()

    /**
     * Opens the socket when it is closed and resumes `sessionId` on `profile`; returns once the
     * host answered. Re-opening the session that is already attached is a no-op.
     */
    suspend fun open(
        sessionId: String,
        profile: String,
        omitMessages: Boolean = false,
    ): HostSessionOpenResult {
        val request = Target(profile, sessionId, omitMessages)
        val held = synchronized(lock) {
            if (attached && target == request) return HostSessionOpenResult.Attached
            target
        }
        // A different session on the same repository: end this one before starting the next,
        // so the host never holds two subscriptions for a chat. An untouched socket (one
        // another chat opened) is joined rather than closed.
        if (held != null) close(silent = true)

        // The Profile chooses the ticket route and, on a relayed host, `/api/ws?profile=`
        // (iOS `HermesConnection.gateway(profile:)`, #1907) before the socket dials. Bound while
        // the session is still closing, so the replaced delegate's Disconnected never reads as
        // this open's loss.
        transport.bind(profile)

        val deferred = CompletableDeferred<HostSessionOpenResult>()
        synchronized(lock) {
            target = request
            attached = false
            closing = false
            attempts = 1
            reconnectScheduled = false
            terminalFailure = false
            canonical = (transport.state as? HermesTransportState.Ready)?.canonicalSessions == true
            replay.reset()
            opening = deferred
        }
        _state.value = HostSessionState.Opening(profile, sessionId)

        // The socket now keeps itself alive: heartbeat, silence probe and network-change probe.
        startLiveness()

        when (val current = transport.state) {
            // A socket another chat opened: nothing to dial, only a resume to write.
            is HermesTransportState.Ready, is HermesTransportState.Attached -> resume()
            HermesTransportState.Connecting -> Unit
            HermesTransportState.Disconnected -> transport.open(this)
        }
        return deferred.await()
    }

    /** Detaches the session (canonical hosts) and closes the socket. */
    fun close() = close(silent = false)

    private fun close(silent: Boolean) {
        val detaches: List<JsonObject>
        synchronized(lock) {
            closing = true
            detaches = subscriptions.release(CONSUMER)
            target = null
            attached = false
            _snapshot.value = null
            opening?.complete(HostSessionOpenResult.Failed(CLOSED_REASON))
            opening = null
            if (!silent) _state.value = HostSessionState.Idle
        }
        stopLiveness()
        detaches.forEach { params -> transport.send(HermesMethod.SessionDetach, params) }
        transport.close("client closing")
    }

    /**
     * Starts the heartbeat once per session and follows the network path while it runs. A
     * reconnect (a dropped socket) keeps the same driver: the replacement socket reports its own
     * `lastFrameAtMillis`, so the silence limit is measured from the new dial.
     */
    private fun startLiveness() {
        liveness.start()
        val alreadyFollowing = synchronized(lock) { networkJob?.isActive == true }
        if (alreadyFollowing) return
        val job = scope.launch {
            networkPaths.collect { path -> liveness.onNetworkPath(path) }
        }
        synchronized(lock) { networkJob = job }
    }

    private fun stopLiveness() {
        liveness.stop()
        val following = synchronized(lock) { networkJob.also { networkJob = null } }
        following?.cancel()
    }

    /**
     * Writes one call on the held session's socket (an approval or clarify answer, iOS
     * `HermesGateway.send`); false when the socket cannot carry it, so the screen keeps its card
     * instead of pretending the answer went out.
     */
    fun send(method: String, params: JsonObject): Boolean = synchronized(lock) {
        if (closing || target == null) return false
        transport.send(method, params) != null
    }

    /**
     * Answers the host's server request [requestId] with a bare response frame (iOS
     * `HermesGateway.respond(toRequest:)`); false when this session is not attached or the
     * socket cannot carry it, so the card stays instead of pretending the answer went out.
     */
    fun respondToRequest(requestId: String, result: JsonObject): Boolean = synchronized(lock) {
        if (closing || target == null) return false
        transport.respond(requestId, result)
    }

    /**
     * Writes one server-request answer that expects a receipt and waits for the host's reply
     * (iOS `HermesConversation.answer`'s `send`, `HermesGateway.send`): `request.answer`,
     * `approval.respond` and a batch's `clarify.lock` all answer this way. A socket that cannot
     * carry the write, or a host that refuses it, is [ServerRequestReply.Uncertain] — the phone
     * never resends on a guess.
     */
    suspend fun answerRequest(method: String, params: JsonObject): ServerRequestReply {
        val settled = AtomicBoolean(false)
        return suspendCancellableCoroutine { continuation ->
            fun settle(reply: ServerRequestReply) {
                if (settled.compareAndSet(false, true)) continuation.resume(reply)
            }
            val writable = synchronized(lock) {
                if (closing || target == null) return@synchronized false
                transport.send(method, params) { frame ->
                    when (frame) {
                        is HermesServerFrame.Response -> settle(
                            ServerRequestReply.Replied(frame.result as? JsonObject ?: JsonObject(emptyMap())),
                        )

                        is HermesServerFrame.Failure -> settle(ServerRequestReply.Uncertain)
                        is HermesServerFrame.Event -> Unit
                        is HermesServerFrame.ServerRequest -> Unit
                    }
                } != null
            }
            if (!writable) settle(ServerRequestReply.Uncertain)
        }
    }

    /**
     * Writes one call on the held session's socket and waits for the host's receipt, a refusal's
     * code included (iOS `HermesConversation.mutate`'s `write`). Retry's cut needs that code:
     * 4018 is the host refusing that row, which hides the button (iOS `retryWasRefused`).
     * [HostCallReply.Uncertain] when no session is attached or the socket cannot carry it.
     */
    suspend fun call(method: String, params: JsonObject): HostCallReply {
        val settled = AtomicBoolean(false)
        return suspendCancellableCoroutine { continuation ->
            fun settle(reply: HostCallReply) {
                if (settled.compareAndSet(false, true)) continuation.resume(reply)
            }
            val writable = synchronized(lock) {
                if (closing || target == null) return@synchronized false
                transport.send(method, params) { frame ->
                    when (frame) {
                        is HermesServerFrame.Response -> settle(
                            HostCallReply.Replied(frame.result as? JsonObject ?: JsonObject(emptyMap())),
                        )

                        is HermesServerFrame.Failure -> {
                            val data = frame.error["data"] as? JsonObject
                            settle(
                                HostCallReply.Refused(
                                    code = (frame.error["code"] as? JsonPrimitive)?.intOrNull,
                                    reason = (data?.get("reason") as? JsonPrimitive)?.contentOrNull,
                                    detail = (data?.get("detail") as? JsonPrimitive)?.contentOrNull,
                                    revision = (data?.get("revision") as? JsonPrimitive)?.intOrNull,
                                    generation = (data?.get("execution_generation") as? JsonPrimitive)?.intOrNull,
                                    message = (frame.error["message"] as? JsonPrimitive)?.contentOrNull
                                        ?.trim()?.takeIf { it.isNotEmpty() },
                                ),
                            )
                        }

                        is HermesServerFrame.Event, is HermesServerFrame.ServerRequest -> Unit
                    }
                } != null
            }
            if (!writable) settle(HostCallReply.Uncertain)
        }
    }

    override fun onState(state: HermesTransportState) {
        when (state) {
            is HermesTransportState.Ready -> {
                synchronized(lock) { canonical = state.canonicalSessions }
                resume()
            }

            HermesTransportState.Disconnected -> lost(LOST_REASON)
            HermesTransportState.Connecting, is HermesTransportState.Attached -> Unit
        }
    }

    override fun onFrame(frame: HermesServerFrame) {
        // A server request is not a transcript event: it asks this socket for an answer, and
        // iOS forwards it before its sequenced-event bookkeeping.
        if (frame is HermesServerFrame.ServerRequest) {
            synchronized(lock) {
                if (closing || target == null) return
                _serverRequests.tryEmit(frame)
            }
            return
        }
        if (frame !is HermesServerFrame.Event) return
        // The handshake and the local "socket opened" marker belong to the transport, not to
        // the transcript: iOS consumes `gateway.ready` before its reader ever delivers.
        if (frame.type == HermesMethod.GatewayReady || frame.type == SOCKET_OPEN) return
        synchronized(lock) {
            if (closing || target == null) return
            val seq = seqOf(frame)
            if (replay.isDuplicate(seq)) return
            replay.adopt(seq)
            _events.tryEmit(HermesEventParser.parse(frame))
        }
    }

    override fun onFailure(message: String) {
        lost(message.ifBlank { LOST_REASON })
    }

    override fun onUnrecoverableFailure(message: String) {
        synchronized(lock) { terminalFailure = true }
        lost(message.ifBlank { LOST_REASON })
    }

    /** Writes the resume for the held session; the reply settles the open and the state. */
    private fun resume() {
        val request: Target
        val isCanonical: Boolean
        synchronized(lock) {
            if (closing || attached) return
            request = target ?: return
            isCanonical = canonical
        }
        if (isCanonical) {
            synchronized(lock) {
                subscriptions.acquire(CONSUMER, request.profile, request.sessionId)
            }
        }
        val params = HermesCalls.sessionResume(
            profile = request.profile,
            sessionId = request.sessionId,
            omitMessages = request.omitMessages,
            canonical = isCanonical,
        )
        val sent = transport.send(HermesMethod.SessionResume, params) { frame ->
            onResumeReply(frame, request, isCanonical)
        }
        if (sent == null) {
            // The socket is not writable (closed between the handshake and the write): nothing
            // was sent, so the chat may fall back to the SSE path rather than wait for a reply.
            lost(UNSENT_REASON)
        }
    }

    private fun onResumeReply(
        frame: HermesServerFrame,
        request: Target,
        isCanonical: Boolean,
    ) {
        when (frame) {
            is HermesServerFrame.Response -> {
                val result = frame.result as? JsonObject
                val reached = (result?.get("session_id") as? JsonPrimitive)?.contentOrNull
                    ?.takeIf { it.isNotBlank() } ?: request.sessionId
                val subscription = (result?.get("subscription_id") as? JsonPrimitive)?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                var attachedNow = false
                val settle = synchronized(lock) {
                    if (closing || target !== request) return
                    if (subscription != null) {
                        // The host may resolve a resume to a newer compression tip; the id it
                        // named is the one a detach must carry.
                        if (reached != request.sessionId) {
                            subscriptions.release(CONSUMER)
                            subscriptions.acquire(CONSUMER, request.profile, reached)
                        }
                        subscriptions.noteSubscription(request.profile, reached, subscription)
                        target = request.copy(sessionId = reached)
                    }
                    attached = true
                    attachedNow = true
                    attempts = 1
                    reconnectScheduled = false
                    // The reply is the chat's snapshot of live state, `inflight` included: the
                    // outcome row is rebuilt from it on every attach and reconnect (iOS reads
                    // it in `readSnapshot`). The id is the one the chat asked for, so a
                    // compression tip the host resolved to still reaches it.
                    if (result != null) _snapshot.value = HostSessionSnapshot(request.sessionId, result)
                    _state.value = HostSessionState.Attached(request.profile, reached, isCanonical && subscription != null)
                    opening.also { opening = null }
                }
                // The snapshot rides outside the lock: its consumers apply it on their own
                // coroutine and must never hold this session's lock while doing so.
                if (attachedNow && result != null) _attachSnapshots.tryEmit(result)
                settle?.complete(HostSessionOpenResult.Attached)
            }

            is HermesServerFrame.Failure -> {
                val reason = refusal(frame.error)
                val settle = synchronized(lock) {
                    if (closing || target !== request) return
                    attached = false
                    _state.value = HostSessionState.Lost(reason, retrying = false)
                    opening.also { opening = null }
                }
                settle?.complete(HostSessionOpenResult.Failed(reason))
            }

            is HermesServerFrame.Event -> Unit
            is HermesServerFrame.ServerRequest -> Unit
        }
    }

    /**
     * The socket ended under the session. Anything the caller did not ask for is retried on
     * `HermesReconnectPolicy`'s backoff; the held session's replay window survives, so a
     * resumed stream does not repeat what the chat already applied.
     */
    private fun lost(reason: String) {
        var request: Target? = null
        var settle: CompletableDeferred<HostSessionOpenResult>? = null
        var waits = 0L
        var launch = false
        var retrying = false
        var notifyDrop = false
        synchronized(lock) {
            if (closing) return
            if (terminalFailure && _state.value is HostSessionState.Lost) return
            request = target ?: return
            attached = false
            notifyDrop = true
            settle = opening.also { opening = null }
            if (!terminalFailure && !reconnectScheduled && HermesReconnectPolicy.shouldRetry(attempts, maximumAttempts)) {
                waits = HermesReconnectPolicy.delayMillis(attempts)
                attempts += 1
                reconnectScheduled = true
                launch = true
            }
            // A drop reported twice (failure, then close) must not clear a retry that is on
            // its way: the state keeps saying so until the replacement is ready.
            retrying = reconnectScheduled
            _state.value = HostSessionState.Lost(reason, retrying = retrying)
        }
        if (notifyDrop) runCatching { onSocketDropped() }
        settle?.complete(HostSessionOpenResult.Failed(reason))
        val held = request ?: return
        if (!launch) return
        scope.launch {
            retryDelay(waits)
            synchronized(lock) {
                if (closing || target !== held) return@launch
                reconnectScheduled = false
            }
            transport.open(this@HostChatSession)
        }
    }

    private fun seqOf(frame: HermesServerFrame.Event): Int? =
        (frame.raw["seq"] as? JsonPrimitive)?.intOrNull

    private fun refusal(error: JsonObject): String {
        val message = (error["message"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        val code = (error["code"] as? JsonPrimitive)?.intOrNull
        return when {
            message != null && code != null -> "$message ($code)"
            message != null -> message
            code != null -> "The host refused the session resume ($code)."
            else -> "The host refused the session resume."
        }
    }

    /**
     * Sends one `file.attach` with exactly the params it is given and waits for the host's
     * answer (iOS `HermesGateway.send`). The socket call lives here, beside the other host
     * writes, so no screen ever holds a frame (ADR-12). A socket that cannot carry the write
     * right now is [FileAttachReply.Unavailable], never a thrown failure.
     */
    suspend fun fileAttach(params: JsonObject): FileAttachReply {
        val settled = AtomicBoolean(false)
        return suspendCancellableCoroutine { continuation ->
            fun settle(reply: FileAttachReply) {
                if (settled.compareAndSet(false, true)) continuation.resume(reply)
            }
            val writable = synchronized(lock) {
                if (closing || target == null) return@synchronized false
                transport.send(HermesMethod.FileAttach, params) { frame ->
                    when (frame) {
                        is HermesServerFrame.Response -> {
                            val result = frame.result as? JsonObject
                            settle(
                                FileAttachReply.Accepted(
                                    refText = (result?.get("ref_text") as? JsonPrimitive)
                                        ?.takeIf { it.isString }
                                        ?.contentOrNull,
                                    path = (result?.get("path") as? JsonPrimitive)
                                        ?.takeIf { it.isString }
                                        ?.contentOrNull,
                                ),
                            )
                        }
                        is HermesServerFrame.Failure -> settle(
                            FileAttachReply.Refused(
                                code = (frame.error["code"] as? JsonPrimitive)?.intOrNull,
                                message = (frame.error["message"] as? JsonPrimitive)?.contentOrNull,
                            ),
                        )

                        is HermesServerFrame.Event -> Unit
                        is HermesServerFrame.ServerRequest -> Unit
                    }
                } != null
            }
            if (!writable) settle(FileAttachReply.Unavailable)
        }
    }

    private companion object {
        /** The repository owns one session per server, so one consumer id is enough. */
        const val CONSUMER = "chat"

        /** The synthetic frame the socket emits on open; it is not a host event. */
        const val SOCKET_OPEN = "socket.open"

        const val EVENT_BUFFER = 256
        const val CLOSED_REASON = "The host session was closed."
        const val LOST_REASON = "The host socket closed."
        const val UNSENT_REASON = "The host socket was not ready to carry the session resume."
    }
}
