package com.uzairansar.hermex.data.screen

import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.Endpoint
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.data.transport.ChatHostTransport
import com.uzairansar.hermex.transport.HermesCalls
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import com.uzairansar.hermex.transport.HermesUpgradePass
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException

/**
 * [ScreenHostCalls] over the app's own transports: the gateway socket for `display.*`, the
 * dashboard's REST routes for hermex-screen, and the dashboard's pass for the plugin's stream.
 *
 * The port target is iOS `BotClient` as `ScreenSource` uses it (`Features/Screen/ScreenSession.swift:105-222`):
 * one call, the host's answer or its refusal. [ScreenSource]'s request builders stay the single
 * description of each call, so this class only moves them.
 *
 * The socket is opened by the first call and awaited until `gateway.ready`, as
 * [com.uzairansar.hermex.data.transport.OpeningMoveHostCalls] does for a Move: a screen's status
 * is the first thing it asks, and a socket that is still minting its ticket could otherwise
 * answer as unsent.
 *
 * **Control, start, stop and removal are here; input and the plugin's setup are not.** Every
 * `display.*` call the screen makes — `display.status`, `display.observe`, `display.start`,
 * `display.stop` and the lease calls — rides the gateway here; `screen-input` (keyboard and
 * pointer) and the plugin's install/restart routes are the next slice's. The refresh token a
 * plugin stream needs is minted here so the picture can be watched now.
 */
internal class ScreenHostClient(
    private val transport: ChatHostTransport,
    private val api: HermesApiClient,
    private val baseUrl: String,
    private val profile: String,
    private val jpegDecoder: RfbJpegDecoder,
    /** `display.lease` events, whole-frame, as `ScreenSession.handleEvent` reads them. */
    private val onLeaseEvent: (JsonObject) -> Unit = {},
    private val readyTimeoutMillis: Long = 8_000,
    private val callTimeoutMillis: Long = 15_000,
) : ScreenHostCalls {

    private val openLock = Mutex()

    /**
     * The socket this client has open: [CompletableDeferred] completes on `gateway.ready`.
     * @Volatile so [close] can forget it without the lock.
     */
    @Volatile
    private var socket: CompletableDeferred<Unit>? = null

    /** The id this gateway connection minted on its last `display.observe`. */
    private var viewerId: String? = null

    /** The dashboard pass a plugin stream rides beside its ticket, minted at `observe`. */
    private var streamPass: HermesUpgradePass? = null

    override suspend fun status(source: ScreenSource): ScreenStatus = try {
        when (source) {
            ScreenSource.BotDesktop -> ScreenStatus.from(send(source.statusRequest(profile)))
            ScreenSource.HostDesktop -> ScreenStatus.host(send(source.statusRequest(profile)))
        }
    } catch (refused: ApiError.Http) {
        // The plugin has gone; stock still reports the lease it left (`ScreenSession.swift:119-124`).
        if (source == ScreenSource.HostDesktop && refused.statusCode == 404) {
            status(ScreenSource.BotDesktop)
        } else {
            throw refused
        }
    }

    override suspend fun observe(source: ScreenSource): ScreenObservation {
        if (source == ScreenSource.HostDesktop) {
            // The plugin's stream rides as `?ticket=` behind the dashboard's own pass.
            streamPass = api.wsTicket().ticket?.takeIf { it.isNotBlank() }
                ?.let(HermesUpgradePass::Ticket)
                ?: throw IOException("the host minted no ticket for the screen stream")
        }
        val reply = send(source.observeRequest(profile, viewerId))
        val observed = when (source) {
            ScreenSource.BotDesktop -> ScreenObservation.fromBot(reply)
            ScreenSource.HostDesktop -> ScreenObservation.fromHost(reply)
        } ?: throw ScreenRefusal(
            // iOS `BotFailure.unsupported`: no ticket means nothing to open, and no retry fixes it.
            ScreenCallFailure(HermesCalls.ERROR_DISPLAY, refusal = null, message = null),
        )
        viewerId = observed.viewerId
        return observed
    }

    override fun streamUrl(source: ScreenSource, ticket: String): String =
        source.streamUrl(baseUrl, ticket, streamPass)
            ?: throw IllegalStateException("a plugin stream needs the dashboard's own pass")

    override suspend fun acquire(source: ScreenSource, viewerId: String): ScreenLease =
        ScreenLease.parse(send(source.acquireRequest(profile, viewerId)).objectAt("lease"))

    override suspend fun release(source: ScreenSource, viewerIds: List<String>): ScreenLease {
        var lease: ScreenLease? = null
        for (viewer in viewerIds) {
            lease = releaseOne(source, viewer)
        }
        return lease ?: ScreenLease(ScreenLease.Holder.Agent, null)
    }

    /**
     * Clears any holder. A plugin route that has gone leaves the hold on every Profile's stock
     * lease, so a 404 falls back to releasing there (`ScreenSession.swift:165-176`).
     */
    override suspend fun releaseAny(source: ScreenSource): ScreenLease = try {
        ScreenLease.parse(send(source.releaseAnyRequest(profile)).objectAt("lease"))
    } catch (refused: ApiError.Http) {
        if (source != ScreenSource.HostDesktop || refused.statusCode != 404) throw refused
        releaseOnEveryProfile(viewerId = null)
    }

    /**
     * Starts this profile's Bot Desktop over the gateway. iOS's `ScreenSource.start`
     * (`ScreenSession.swift:166-168`) discards the answer: `display.start` resolves to the
     * status fields once the desktop is up, and a refusal (too little memory, missing packages)
     * arrives as a 5300 failure whose message is the host's own words. The host waits up to 15 s
     * for its launcher (`bots/desktop/runtime.py::start`), so this call is given longer than the
     * rest: a reply cut off at the socket would read as a refusal it never was.
     */
    override suspend fun start(source: ScreenSource) {
        send(source.startRequest(profile), timeoutMillis = START_TIMEOUT_MILLIS)
    }

    /**
     * Stops the screen over the gateway. iOS sends this from either source
     * (`ScreenSession.swift:214-217`), and `force` rides only when forcing: a host refuses a
     * screen a person holds with `viewer_mismatch` otherwise.
     */
    override suspend fun stop(source: ScreenSource, force: Boolean) {
        send(source.stopRequest(profile, force))
    }

    /**
     * Removes hermex-screen from this Profile (`plugins.manage`, `action: remove`). iOS reaches
     * the same method through `HermesPluginsClient.remove(key:profile:)` when its Screen was
     * opened from the Plugins page (`ScreenSession.swift:846-848`, `HermesPluginsClient.swift:328-330`).
     */
    override suspend fun removePlugin() {
        gateway(HermesMethod.PluginsManage, HermesCalls.pluginsRemove(profile, ScreenPlugin.NAME))
    }

    override suspend fun pluginState(): ScreenPlugin.State = try {
        ScreenPlugin.State.from(HTTP_OK, api.screenCall(Endpoint.ScreenCapabilities, ScreenSource.HTTP_GET))
            ?: throw IOException("the dashboard answered /capabilities without a state")
    } catch (refused: ApiError.Http) {
        // A 404's body names which of the plugin's off states this is (`ScreenPlugin.State`).
        ScreenPlugin.State.from(refused.statusCode, parseJsonObject(refused.body)) ?: throw refused
    }

    override suspend fun pluginVersion(): com.uzairansar.hermex.push.PushPluginVersion? =
        runCatching {
            api.screenCall(Endpoint.ScreenCapabilities, ScreenSource.HTTP_GET)
        }.getOrNull()?.let { com.uzairansar.hermex.push.HermexPushPlugin.loadedVersion(it) }

    override suspend fun installedPluginVersion(): com.uzairansar.hermex.push.PushPluginVersion? =
        runCatching {
            gateway(
                HermesMethod.PluginsManage,
                buildJsonObject { put("action", "list") },
            )
        }.getOrNull()?.let { body ->
            com.uzairansar.hermex.push.HermexPushPlugin.hostListing(body, named = ScreenPlugin.NAME)?.installed
        }

    override suspend fun installPlugin(ref: String): Boolean =
        api.dashboardInstallPlugin(ScreenPlugin.INSTALL_IDENTIFIER, ref)

    override suspend fun restartCanRestart(): Boolean {
        val body = api.hermesPushCapabilities() ?: return false
        val routes = (body["routes"] as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { value -> value.isString }?.content }
            .orEmpty()
        return "POST /restart" in routes
    }

    override fun jpegDecoder(): RfbJpegDecoder = jpegDecoder

    override fun close() {
        socket = null
        transport.close("screen closed")
    }

    // MARK: - One release

    /**
     * One id's release. A plugin route that has gone leaves the hold on every Profile's stock
     * lease, so a 404 falls back to releasing there (`ScreenSession.swift:165-207`).
     */
    private suspend fun releaseOne(source: ScreenSource, viewerId: String?): ScreenLease = try {
        val hold = ScreenHold(listOfNotNull(viewerId), isConfirmed = true, lastInputEpochMillis = 0L, source = source)
        val requests = source.releaseRequests(hold, profile)
        var lease: ScreenLease? = null
        for (request in requests) {
            lease = ScreenLease.parse(send(request).objectAt("lease"))
        }
        lease ?: ScreenLease(ScreenLease.Holder.Agent, null)
    } catch (refused: ApiError.Http) {
        if (source != ScreenSource.HostDesktop || refused.statusCode != 404) throw refused
        releaseOnEveryProfile(viewerId)
    }

    /** The stock release a plugin route's 404 needs: every Profile, then this one last. */
    private suspend fun releaseOnEveryProfile(viewerId: String?): ScreenLease {
        val roster = send(ScreenSource.rosterRequest())
        val names = (roster["profiles"] as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.stringAt("name") }
            .orEmpty()
        var lease: ScreenLease? = null
        for (request in ScreenSource.BotDesktop.releaseFallbackRequests(profile, viewerId, names)) {
            lease = ScreenLease.parse(send(request).objectAt("lease"))
        }
        return lease ?: ScreenLease(ScreenLease.Holder.Agent, null)
    }

    // MARK: - Transport

    /** Moves one of [ScreenSource]'s requests, and returns what the host answered. */
    private suspend fun send(
        request: ScreenRequest,
        timeoutMillis: Long = callTimeoutMillis,
    ): JsonObject = when (request) {
        is ScreenRequest.Gateway -> gateway(request.method, request.params, timeoutMillis)
        is ScreenRequest.Rest -> api.screenCall(request.endpoint, request.httpMethod, request.body)
            ?: JsonObject(emptyMap())
    }

    /** One `display.*` call over the gateway socket, opened on the first one. */
    private suspend fun gateway(
        method: String,
        params: JsonObject,
        timeoutMillis: Long = callTimeoutMillis,
    ): JsonObject {
        repeat(SEND_ATTEMPTS) {
            awaitReady()
            val reply = CompletableDeferred<JsonObject>()
            val sent = transport.send(method, params) { frame -> answer(frame, reply) }
            if (sent != null) {
                return withTimeoutOrNull(timeoutMillis) { reply.await() }
                    ?: throw IOException("the host did not answer $method")
            }
            // Nothing could carry the call: the screen left the foreground, or the link dropped,
            // and [close] ended that socket. iOS dials before every call (`BotClient`), so the
            // next attempt mints a new socket rather than reading the closed one as a refusal.
            dropSocket()
        }
        throw IOException("the host socket cannot carry $method")
    }

    /** One frame the host sent for this call: its answer, its refusal, or nothing to read. */
    private fun answer(frame: HermesServerFrame, reply: CompletableDeferred<JsonObject>) {
        when (frame) {
            is HermesServerFrame.Response ->
                reply.complete(frame.result as? JsonObject ?: JsonObject(emptyMap()))
            is HermesServerFrame.Failure -> reply.completeExceptionally(
                ScreenRefusal(
                    // A frame with no numeric code is the host refusing in a shape this build
                    // does not know; iOS reads it as a plain rejection (`ScreenCallFailure`).
                    ScreenCallFailure.from(frame.error)
                        ?: ScreenCallFailure(HermesCalls.ERROR_DISPLAY, null, null),
                ),
            )
            is HermesServerFrame.Event, is HermesServerFrame.ServerRequest -> Unit
        }
    }

    private suspend fun awaitReady() {
        val gate = ensureSocket()
        val settled = withTimeoutOrNull(readyTimeoutMillis) { runCatching { gate.await() }.isSuccess }
        if (settled == true) return
        // A mint that failed, a refused upgrade, or a socket that never reached `gateway.ready`:
        // forget it, so the next call opens a new one instead of trusting a dead gate.
        dropSocket()
        throw IOException("the host socket is not ready")
    }

    /** The open socket's gate, or a freshly dialled one: one connection per Screen, re-minted. */
    private suspend fun ensureSocket(): CompletableDeferred<Unit> = openLock.withLock {
        val current = socket
        if (current != null && (!current.isCompleted || current.getCompletionExceptionOrNull() == null)) {
            return@withLock current
        }
        val gate = CompletableDeferred<Unit>()
        socket = gate
        transport.open(listener(gate))
        gate
    }

    /**
     * Ends this screen's socket and forgets it, so the next call dials again. A refused ticket or
     * a dropped link must not be retried on the same connection: iOS mints a new one per attempt.
     */
    private fun dropSocket() {
        socket = null
        transport.close("screen socket replaced")
    }

    private fun listener(gate: CompletableDeferred<Unit>) = object : ChatHostTransport.Listener {
        override fun onState(state: HermesTransportState) {
            when (state) {
                is HermesTransportState.Ready, is HermesTransportState.Attached -> gate.complete(Unit)
                else -> Unit
            }
        }

        override fun onFrame(frame: HermesServerFrame) {
            if (frame !is HermesServerFrame.Event || frame.type != LEASE_EVENT) return
            // The session reads the whole frame: `type` and `payload` are what it filters on.
            onLeaseEvent(
                buildJsonObject {
                    put("type", frame.type)
                    put("payload", frame.payload)
                },
            )
        }

        override fun onFailure(message: String) {
            gate.completeExceptionally(IOException(message))
        }
    }

    private companion object {
        const val HTTP_OK = 200

        /** One write, and one on a socket minted because the first had gone (`BotClient`'s dial). */
        const val SEND_ATTEMPTS = 2

        /** `display.start` blocks until the desktop is published; the host waits 15 s itself. */
        const val START_TIMEOUT_MILLIS = 45_000L

        /** `display.lease`: every attached screen hears who holds it (`ScreenSession.swift:1022-1060`). */
        const val LEASE_EVENT = "display.lease"
    }
}

private fun JsonObject.objectAt(key: String): JsonObject? = get(key) as? JsonObject

private fun JsonObject.stringAt(key: String): String? =
    (get(key) as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
