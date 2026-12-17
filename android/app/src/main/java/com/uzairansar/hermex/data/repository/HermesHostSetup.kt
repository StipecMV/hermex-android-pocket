package com.uzairansar.hermex.data.repository

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * The session list's `setup.status` read (#1893, iOS `readHermesSetup` /
 * `HermesCall.setupStatus`): whether a Profile has a working model provider. Null means no
 * call was made; a host that does not know the method is [Unsupported].
 */
fun interface HermesHostSetup {
    suspend fun read(profile: String): HermesHostSetupResult
}

sealed interface HermesHostSetupResult {
    /** The host answered; null when it omitted `provider_configured`. */
    data class Ready(val providerConfigured: Boolean?) : HermesHostSetupResult

    /** The host refused with -32601: this socket never asks again. */
    data object Unsupported : HermesHostSetupResult

    /** The read never landed; the banner shows nothing new. */
    data object Failed : HermesHostSetupResult
}

/** Reads `provider_configured` from a `setup.status` reply (iOS `reply["provider_configured"].flag`). */
object HermesHostSetupReply {
    fun providerConfigured(reply: JsonObject): Boolean? =
        (reply["provider_configured"] as? JsonPrimitive)?.booleanOrNull
}
