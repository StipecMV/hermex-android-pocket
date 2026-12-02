package com.uzairansar.hermex.push

import com.uzairansar.hermex.BuildConfig

/**
 * Which relay environment this build's device tokens belong to (iOS `PushEnvironment`,
 * `Push/PushEnvironment.swift` in 2.2.0).
 *
 * iOS reads the `aps-environment` entitlement, because Apple rejects a token registered
 * under the wrong one and the relay then revokes the device — "push silently stopped
 * working". Android has no entitlement; the same intent is met by the build type: a debug
 * build installs alongside the release build and its tokens are never production ones. The
 * value is never guessed from anything else, and an unknown string is nil rather than a
 * default.
 */
enum class PushRelayEnvironment(val wireValue: String) {
    Sandbox("sandbox"),
    Production("production"),
    ;

    companion object {
        fun forBuild(debuggable: Boolean): PushRelayEnvironment = if (debuggable) Sandbox else Production

        fun fromWire(value: String): PushRelayEnvironment? =
            entries.firstOrNull { it.wireValue == value.trim() }
    }
}

/**
 * Everything about *this build and this install* a relay registration names (iOS
 * `PushBuildIdentity`, plus the per-install half APNs never needed).
 *
 * Two halves make one device:
 *  - the **token id** — the value the push transport mints and rotates (APNs on iOS, FCM
 *    on Android once F8 lands; this slice takes it as a parameter instead of minting one);
 *  - the **app instance id** — a random 128-bit id minted once per app-data lifetime and
 *    kept in [com.uzairansar.hermex.data.secure.SecretStore]. It survives token rotation,
 *    so a re-registration is recognised as the same phone; an app-data wipe (reinstall)
 *    mints a new one, which is what makes a reinstall a new device rather than a silent
 *    takeover of the old one.
 *
 * The relay has no field for the instance id: it keys a device by `(install, device_token)`
 * and refuses an unknown key in the body with a 400. So [applicationId] and [environment]
 * go on the wire, and the instance id stays local — see `docs/porting/deviations.md`.
 */
data class PushDeviceIdentity(
    /** Sent as the relay's `bundle_id`; Android's `applicationId`. */
    val applicationId: String,
    val environment: PushRelayEnvironment,
    val appInstanceId: String,
) {
    val isWellFormed: Boolean
        get() = applicationId.isNotBlank() && PushAppInstance.isWellFormed(appInstanceId)

    /** No secret here, so a log line is harmless; kept explicit for symmetry with the pairing. */
    override fun toString(): String =
        "PushDeviceIdentity(applicationId=$applicationId, " +
            "environment=${environment.wireValue}, appInstanceId=$appInstanceId)"

    companion object {
        /** This build's half of the identity; the caller supplies the stored instance id. */
        fun forThisBuild(appInstanceId: String): PushDeviceIdentity = PushDeviceIdentity(
            applicationId = BuildConfig.APPLICATION_ID,
            environment = PushRelayEnvironment.forBuild(BuildConfig.DEBUG),
            appInstanceId = appInstanceId,
        )
    }
}

/** Minting and validating the per-install id; no storage, so the format is testable alone. */
object PushAppInstance {
    private const val BYTES = 16

    /** 32 lowercase hex characters — a UUID's entropy without the dashes to escape. */
    fun mint(random: java.security.SecureRandom = java.security.SecureRandom()): String {
        val bytes = ByteArray(BYTES).also(random::nextBytes)
        return bytes.joinToString(separator = "") { byte ->
            (byte.toInt() and 0xFF).toString(16).padStart(2, '0')
        }
    }

    fun isWellFormed(value: String): Boolean =
        value.length == 32 && value.all { it in '0'..'9' || it in 'a'..'f' }
}
