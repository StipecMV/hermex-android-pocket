package com.uzairansar.hermex.push

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
 * Deliberately silent: the relay's answer is a status, its body is not parsed (iOS does the
 * same), and no failure carries more than a number.
 */
class OkHttpPushRelayClient(client: OkHttpClient) : PushRelayRegistering {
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
    }
}
