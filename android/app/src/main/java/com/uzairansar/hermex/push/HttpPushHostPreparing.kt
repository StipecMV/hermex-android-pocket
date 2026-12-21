package com.uzairansar.hermex.push

import com.uzairansar.hermex.core.network.CustomHeader
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.core.network.SameOriginCustomHeaderInterceptor
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URI

/**
 * [PushHostPreparing] over the app's own HTTP stack (iOS `BotDashboardClient`): the saved
 * session cookie, the server's custom headers and the app's transport policy apply exactly
 * as they do elsewhere, so a host the app already signs in to needs no second credential.
 *
 * The routes and bodies come from [PushHostApi], never from a string built here. A request
 * that never got an answer is reported as [PushHostState.UNREACHED], which the screen renders
 * as "could not be reached" rather than as an HTTP code.
 */
class HttpPushHostPreparing(
    private val baseUrl: HttpUrl,
    client: OkHttpClient,
    customHeaders: () -> List<CustomHeader> = { emptyList() },
) : PushHostPreparing {
    private val jsonMediaType = "application/json".toMediaType()

    private val client: OkHttpClient = client.newBuilder()
        .addNetworkInterceptor(SameOriginCustomHeaderInterceptor(baseUrl, customHeaders))
        .build()

    override suspend fun readPairing(): PushPairingRead {
        val answer = request("GET", PushPairingHostApi.pairingUrl(baseUrl.toString()), null)
            ?: return PushPairingRead.Refused(PushHostState.UNREACHED)
        return PushPairingHostApi.readPairing(answer.first, answer.second)
    }

    /** Only a 2xx hub reply says anything; the rest is "the host could not be read". */
    override suspend fun pluginOnDisk(): Boolean? {
        val answer = request("GET", PushHostApi.hubUrl(baseUrl.toString()), null) ?: return null
        if (answer.first !in 200..299) return null
        return PushHostApi.pluginOnDisk(answer.second)
    }

    override suspend fun setRelayAddress(value: String): Int =
        status("PUT", PushHostApi.environmentUrl(baseUrl.toString()), PushHostApi.relayEnvironmentBody(value))

    /** `GET api/env` only says whether the key is set (the value is masked), which is enough. */
    override suspend fun hasRelayAddress(): Boolean? {
        val answer = request("GET", PushHostApi.environmentUrl(baseUrl.toString()), null) ?: return null
        if (answer.first !in 200..299) return null
        return PushHostApi.relayAddressPresent(answer.second)
    }

    override suspend fun installPlugin(): Int =
        status("POST", PushHostApi.installUrl(baseUrl.toString()), PushHostApi.installBody())

    override suspend fun setPluginEnabled(enabled: Boolean): Int =
        status("POST", PushHostApi.pluginUrl(baseUrl.toString(), enabled), PushHostApi.EMPTY_BODY)

    override suspend fun restartGateway(): Int =
        status("POST", PushHostApi.gatewayRestartUrl(baseUrl.toString()), PushHostApi.EMPTY_BODY)

    override suspend fun loadedPluginVersion(): PushPluginVersion? {
        val answer = request("GET", PushPairingHostApi.capabilitiesUrl(baseUrl.toString()), null) ?: return null
        if (answer.first !in 200..299) return null
        return PushPairingHostApi.decodeCapabilities(answer.second).pluginVersion
    }

    override suspend fun installedPluginVersion(): PushPluginVersion? {
        val answer = request("GET", PushHostApi.hubUrl(baseUrl.toString()), null) ?: return null
        if (answer.first !in 200..299) return null
        val body = runCatching { HermesJson.parseToJsonElement(answer.second) as? JsonObject }.getOrNull()
        return HermexPushPlugin.installedVersion(body)
    }

    private suspend fun status(method: String, url: String, body: String): Int =
        request(method, url, body)?.first ?: PushHostState.UNREACHED

    /** The status and body, or null when the request never got an answer. */
    private suspend fun request(method: String, url: String, body: String?): Pair<Int, String>? =
        withContext(Dispatchers.IO) {
            val address = httpUrl(url) ?: return@withContext null
            val builder = Request.Builder().url(address).header("Accept", "application/json")
            val request = when (method) {
                "GET" -> builder.get()
                "PUT" -> builder.put((body ?: PushHostApi.EMPTY_BODY).toRequestBody(jsonMediaType))
                else -> builder.post((body ?: PushHostApi.EMPTY_BODY).toRequestBody(jsonMediaType))
            }.build()
            try {
                client.newCall(request).execute().use { response ->
                    response.code to response.body.string()
                }
            } catch (transport: IOException) {
                null
            }
        }

    /**
     * A route as an [HttpUrl], built with [HttpUrl.Builder] on purpose: under K2 the
     * `String.toHttpUrl()` extension does not type-check against the `String` the route
     * helpers return (#141). The server key may carry a path prefix (`https://host/hermes/`),
     * which the encoded path keeps.
     */
    private fun httpUrl(route: String): HttpUrl? = runCatching {
        val uri = URI(route)
        val scheme = requireNotNull(uri.scheme) { "The server URL has no scheme." }
        HttpUrl.Builder()
            .scheme(scheme)
            .host(requireNotNull(uri.host) { "The server URL has no host." }.removeSurrounding("[", "]"))
            .port(if (uri.port == -1) HttpUrl.defaultPort(scheme) else uri.port)
            .encodedPath(uri.rawPath ?: "/")
            .build()
    }.getOrNull()
}
