package com.uzairansar.hermex.push

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The two device routes the relay exposes, and the one body it accepts (iOS
 * `PushRelayClient.devicesURL` / `DeviceRegistration`; the shapes are the relay's own
 * contract, documented in `docs/porting/push-pairing-host-api.md`).
 *
 * Nothing here is a client: the transport slice decides the call. URLs are built from a
 * normalised [PushRelayAddress] and never carry anything but the install key and the device
 * token — no query, no credentials, no fragment. The install key is a bearer capability in
 * the *path*, so no URL built here may be logged.
 */
object PushRelayDeviceApi {
    /** `POST` to register (or refresh) this device, `DELETE` …/{token} to revoke it. */
    fun devicesUrl(relayUrl: String, installKey: String): String? {
        if (!PushPairingKeys.isWellFormedInstallKey(installKey)) return null
        return PushRelayAddress.resolve(relayUrl, "installs/$installKey/devices")
    }

    fun deviceUrl(relayUrl: String, installKey: String, deviceToken: String): String? {
        val devices = devicesUrl(relayUrl, installKey) ?: return null
        if (deviceToken.isBlank()) return null
        return "$devices/${encodeSegment(deviceToken)}"
    }

    /**
     * The relay's strict registration body: `device_token`, `bundle_id`, `environment`,
     * `prefs`. A field added here that the relay does not know is a 400, so the per-install
     * app instance id deliberately stays out of it.
     */
    fun registrationBody(
        token: String,
        identity: PushDeviceIdentity,
        preferences: PushPreferences,
    ): JsonObject = buildJsonObject {
        put("device_token", token)
        put("bundle_id", identity.applicationId)
        put("environment", identity.environment.wireValue)
        put("prefs", preferences.toJson())
    }

    /**
     * One path segment, RFC 3986 unreserved characters only. An FCM token is already
     * URL-safe, but the rule has to hold for whatever a future transport mints.
     */
    fun encodeSegment(value: String): String = buildString {
        value.toByteArray(Charsets.UTF_8).forEach { byte ->
            val char = byte.toInt().toChar()
            if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' ||
                char == '-' || char == '.' || char == '_' || char == '~'
            ) {
                append(char)
            } else {
                append('%').append(
                    (byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0'),
                )
            }
        }
    }
}
