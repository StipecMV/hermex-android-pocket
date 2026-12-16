package com.uzairansar.hermex.push

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The relay routes the client speaks, and the bodies it accepts (iOS
 * `PushRelayClient.devicesURL` / `activityURL` / `DeviceRegistration`; the shapes are the
 * relay's own contract, documented in `docs/porting/push-pairing-host-api.md`).
 *
 * Nothing here is a client: the transport slice decides the call. URLs are built from a
 * normalised [PushRelayAddress] and never carry anything but the install key, the device
 * token and the session — no query, no credentials, no fragment. The install key is a
 * bearer capability in the *path*, so no URL built here may be logged.
 */
object PushRelayDeviceApi {
    /**
     * The relay's fixed test group: `"7e57"` repeated eight times, iOS `TestNotification.group`.
     * A fresh event id keeps a second test from being deduplicated; the fixed thread and
     * collapse ids make it replace the first banner instead of stacking.
     */
    val TEST_GROUP: String = "7e57".repeat(8)

    /** `POST` to register (or refresh) this device, `DELETE` …/{token} to revoke it. */
    fun devicesUrl(relayUrl: String, installKey: String): String? {
        if (!PushPairingKeys.isWellFormedInstallKey(installKey)) return null
        return PushRelayAddress.resolve(relayUrl, "installs/$installKey/devices")
    }

    /** `POST .../installs/{install_key}/notify` — the plugin's own route, taken by the test. */
    fun notifyUrl(relayUrl: String, installKey: String): String? {
        if (!PushPairingKeys.isWellFormedInstallKey(installKey)) return null
        return PushRelayAddress.resolve(relayUrl, "installs/$installKey/notify")
    }

    /**
     * The strict test-notify body (iOS `TestNotification`): exactly the relay's nine keys,
     * an unknown or missing one a 400. `source: other` makes a tap only open the app.
     *
     * [eventId] is the caller-minted UUID without dashes, lowercased; [sentAt] is epoch
     * seconds. Both are parameters so the JVM suite can assert the exact body.
     */
    fun testNotificationBody(eventId: String, sentAt: Long, sealed: String): JsonObject =
        buildJsonObject {
            put("v", 1)
            put("event_id", eventId)
            put("thread_id", TEST_GROUP)
            put("session_id", "hermex-test")
            put("source", "other")
            put("is_subagent", false)
            put("sent_at", sentAt)
            put("kind", "reply")
            put("collapse_id", TEST_GROUP)
            put("sealed", sealed)
        }

    fun deviceUrl(relayUrl: String, installKey: String, deviceToken: String): String? {
        val devices = devicesUrl(relayUrl, installKey) ?: return null
        if (deviceToken.isBlank()) return null
        return "$devices/${encodeSegment(deviceToken)}"
    }

    /**
     * `PUT` to register one card's activity token for [sessionID], `DELETE` to retire it
     * (iOS `PushRelayClient.activityURL`). The session is one opaque path segment, so any
     * slash or percent sign is encoded rather than splitting the path.
     */
    fun activityUrl(
        relayUrl: String,
        installKey: String,
        deviceToken: String,
        sessionID: String,
    ): String? {
        val device = deviceUrl(relayUrl, installKey, deviceToken) ?: return null
        if (sessionID.isBlank()) return null
        return "$device/activities/${encodeSegment(sessionID)}"
    }

    /**
     * The activity route's only body (iOS `PushRelayClient.registerActivity`):
     * `{"activity_token": "…"}`. Nothing else is sent.
     */
    fun activityBody(token: String): JsonObject = buildJsonObject {
        put("activity_token", token)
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
