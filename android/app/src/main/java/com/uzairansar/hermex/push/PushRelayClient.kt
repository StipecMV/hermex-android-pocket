package com.uzairansar.hermex.push

import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Registering and revoking this device at one install's relay (iOS `PushRelayRegistering`).
 *
 * A seam, not a convenience: [PushDeviceRegistrar] takes it so the whole reinstall /
 * rotation path can be asserted against a host that records calls, without a socket.
 */
interface PushRelayRegistering {
    /**
     * `POST {relay}/installs/{install_key}/devices`. Registering the same token again
     * replaces that device's preferences — it is the launch refresh as well as the first
     * pairing's call — so a repeated call never adds a second device.
     */
    suspend fun registerDevice(
        token: String,
        identity: PushDeviceIdentity,
        pairing: PushPairing,
    ): PushRelayCall

    /** `DELETE …/devices/{token}`. Idempotent: a token the relay already dropped is a 200. */
    suspend fun deleteDevice(token: String, pairing: PushPairing): PushRelayCall

    /**
     * What the relay said about Settings' test notification (iOS `PushRelayTestOutcome`):
     * any 200 is delivered, because Apple accepted every banner or the relay had already
     * sent this event. One call is one request, with no retry: each tap costs relay quota.
     */
    suspend fun sendTestNotification(pairing: PushPairing): PushRelayTestOutcome
}

/**
 * Registering and retiring the card's activity token at one install's relay (iOS
 * `PushActivityRelaying`, `Push/PushRelayClient.swift:11-14`).
 *
 * A seam like [PushRelayRegistering]: [PushActivityRegistrar] takes it so the serialized
 * PUT/DELETE ordering is asserted against a host that records calls, without a socket.
 */
interface PushActivityRelaying {
    /** `PUT {relay}/installs/{install_key}/devices/{token}/activities/{session}`. */
    suspend fun registerActivity(
        token: String,
        sessionID: String,
        deviceToken: String,
        pairing: PushPairing,
    ): PushRelayCall

    /** `DELETE` on the same route. Idempotent: a token the relay already dropped is a 200. */
    suspend fun deleteActivity(
        sessionID: String,
        deviceToken: String,
        pairing: PushPairing,
    ): PushRelayCall
}

/**
 * What the relay said about Settings' test notification (iOS `PushRelayTestOutcome`).
 * Any 200 is delivered: Apple accepted every banner, or the relay had already sent this
 * event.
 */
sealed interface PushRelayTestOutcome {
    data object Delivered : PushRelayTestOutcome

    /** No answer at all: this phone is offline, or the relay's host is down. */
    data object Unreachable : PushRelayTestOutcome

    /**
     * This pairing's install or preview key is not one the relay or the phone could use,
     * so nothing was sent.
     */
    data object UnusablePairing : PushRelayTestOutcome

    /**
     * Any other answer. [result] is the relay's own code (`apns_rejected`, `delivery_retry`,
     * `event_limit`, ...), null when the body was not the relay's JSON, such as a hosting
     * refusal page.
     */
    data class Rejected(val status: Int, val result: String?) : PushRelayTestOutcome
}

/**
 * What the relay said, or why it could not be asked. Statuses are the ones the relay
 * documents: 400 a body or environment it rejects, 409 the install at its device limit,
 * 503 its storage or push provider unavailable (retry). Only a 2xx is [Ok].
 */
sealed interface PushRelayCall {
    data object Ok : PushRelayCall

    /** The relay answered, but not with success. */
    data class Refused(val status: Int) : PushRelayCall

    /** No answer at all: offline, DNS, TLS, timeout, or a connection dropped mid-flight. */
    data object Unreachable : PushRelayCall

    /**
     * Nothing was sent: the pairing has no address the relay could serve, or the token and
     * identity are not something a registration body can carry. Sending would be a 400.
     */
    data object UnusableRequest : PushRelayCall
}

/**
 * The relay is a different host from the user's Hermes server and speaks a tiny contract of
 * its own, so it does not go through `Endpoint`/`HermesApiClient`: those carry the server's
 * cookie session, and none of it belongs on the relay.
 *
 * The install key is a bearer capability in the path, so:
 *  - no URL built here is logged, attached to an error, or included in a [PushRelayCall];
 *  - redirects are not followed, because a 307 would replay the path — key included — to
 *    whichever host the answer named.
 *
 * Deliberately silent: a registration's answer is a status and its body is not parsed, and no
 * failure carries more than a number. The test notification's refusal is the one answer whose
 * `result` word is read, as iOS does — it is a code, never key material or a URL.
 */
class OkHttpPushRelayClient(client: OkHttpClient) : PushRelayRegistering, PushActivityRelaying {
    private val client: OkHttpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    override suspend fun registerDevice(
        token: String,
        identity: PushDeviceIdentity,
        pairing: PushPairing,
    ): PushRelayCall {
        val url = PushRelayDeviceApi.devicesUrl(pairing.relayUrl, pairing.installKey)
            ?: return PushRelayCall.UnusableRequest
        if (token.isBlank() || !identity.isWellFormed || !pairing.isUsable) {
            return PushRelayCall.UnusableRequest
        }
        val body = PushRelayDeviceApi.registrationBody(token, identity, pairing.preferences)
        val request = Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .build()
        return send(request)
    }

    override suspend fun deleteDevice(token: String, pairing: PushPairing): PushRelayCall {
        val url = PushRelayDeviceApi.deviceUrl(pairing.relayUrl, pairing.installKey, token)
            ?: return PushRelayCall.UnusableRequest
        val request = Request.Builder().url(url).delete().build()
        return send(request)
    }

    /**
     * Registers one card's activity token for [sessionID] (iOS
     * `PushRelayClient.registerActivity`, `Push/PushRelayClient.swift:78-84`): a `PUT` to
     * `…/devices/{deviceToken}/activities/{session}` with the strict
     * `{"activity_token": "…"}` body. A blank token or a session that cannot be a path
     * segment is refused before anything is sent — the relay would answer 400.
     */
    override suspend fun registerActivity(
        token: String,
        sessionID: String,
        deviceToken: String,
        pairing: PushPairing,
    ): PushRelayCall {
        val url = PushRelayDeviceApi.activityUrl(pairing.relayUrl, pairing.installKey, deviceToken, sessionID)
            ?: return PushRelayCall.UnusableRequest
        if (token.isBlank()) return PushRelayCall.UnusableRequest
        val body = PushRelayDeviceApi.activityBody(token)
        val request = Request.Builder()
            .url(url)
            .put(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .build()
        return send(request)
    }

    /** Retires the card's activity route (iOS `PushRelayClient.deleteActivity`, lines 86-90). */
    override suspend fun deleteActivity(
        sessionID: String,
        deviceToken: String,
        pairing: PushPairing,
    ): PushRelayCall {
        val url = PushRelayDeviceApi.activityUrl(pairing.relayUrl, pairing.installKey, deviceToken, sessionID)
            ?: return PushRelayCall.UnusableRequest
        val request = Request.Builder().url(url).delete().build()
        return send(request)
    }

    /**
     * Posts one `reply` event down the plugin's own route, so the test crosses the real
     * relay → FCM → notification path to every phone paired with this install (iOS
     * `PushRelayClient.sendTestNotification`). One call is one request, with no retry —
     * unlike [send], a refusal's `result` word is read, because Settings names what refused
     * it (Apple/FCM, the relay, or the relay's hosting). The install key stays in the path
     * and is never logged.
     *
     * The preview text is the English source iOS localizes (`String(localized:)`); the
     * catalog carries the same words, so the sealed text is identical to iOS's.
     */
    override suspend fun sendTestNotification(pairing: PushPairing): PushRelayTestOutcome {
        val url = PushRelayDeviceApi.notifyUrl(pairing.relayUrl, pairing.installKey)
            ?: return PushRelayTestOutcome.UnusablePairing
        if (!pairing.isUsable) return PushRelayTestOutcome.UnusablePairing
        val sealed = PushPreviewCipher.seal(
            title = TEST_TITLE,
            body = TEST_BODY,
            previewKey = pairing.previewKey,
            installHash = PushInstallHash.of(pairing.installKey),
        ) ?: return PushRelayTestOutcome.UnusablePairing
        val eventId = UUID.randomUUID().toString().replace("-", "").lowercase()
        val sentAt = System.currentTimeMillis() / 1000
        val body = PushRelayDeviceApi.testNotificationBody(eventId, sentAt, sealed)
        val request = Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .build()
        return withContext(Dispatchers.IO) {
            try {
                client.newCall(request).execute().use { response ->
                    if (response.code == 200) {
                        PushRelayTestOutcome.Delivered
                    } else {
                        val result = runCatching {
                            response.body.string().let { text ->
                                (com.uzairansar.hermex.core.network.HermesJson.parseToJsonElement(text) as? JsonObject)
                                    ?.get("result")
                                    ?.let { (it as? JsonPrimitive)?.contentOrNull }
                            }
                        }.getOrNull()
                        PushRelayTestOutcome.Rejected(response.code, result)
                    }
                }
            } catch (transport: IOException) {
                PushRelayTestOutcome.Unreachable
            }
        }
    }

    private suspend fun send(request: Request): PushRelayCall = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) PushRelayCall.Ok else PushRelayCall.Refused(response.code)
            }
        } catch (transport: IOException) {
            PushRelayCall.Unreachable
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()

        /** The sealed preview's words (iOS `String(localized:)`, catalogued identically). */
        private const val TEST_TITLE = "Hermex test notification"
        private const val TEST_BODY = "Push through this server’s relay reached this device."
    }
}
