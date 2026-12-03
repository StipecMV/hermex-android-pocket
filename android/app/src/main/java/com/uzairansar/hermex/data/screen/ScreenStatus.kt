package com.uzairansar.hermex.data.screen

import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.transport.HermesCalls
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * The answer to `display.status`, or the same fields `display.observe` and `display.start` carry.
 * Read tolerantly: a host may add, rename or drop a field, and no caller needs them all.
 *
 * Port of iOS `ScreenStatus` (`Features/Screen/ScreenSession.swift:30-55`).
 */
data class ScreenStatus(
    val supported: Boolean,
    val installed: Boolean,
    val running: Boolean,
    /** Why it can't start now: too little memory, or a sandbox image with no desktop. */
    val blocker: String?,
    /** What installs the desktop on this host, as the user would type it there. */
    val installCommand: String?,
    val lease: ScreenLease,
    /** Names this screen in the `display.lease` event, which reaches every attached client. */
    val profileKey: String?,
    /** What only a host desktop reports; null on a bot's own. */
    val host: ScreenHostFacts? = null,
) {
    companion object {
        /**
         * A stock host's answer. Absent `supported` reads as false and absent `running` as false;
         * absent `installed` reads as true, because a host that omits it has shown no sign of
         * lacking anything (iOS `:46-49`). `blocker` and `install_command` are trimmed, and an
         * empty one is no answer at all (`String.nonEmptyTrimmed`, `:1188-1192`).
         */
        fun from(json: JsonObject?): ScreenStatus = ScreenStatus(
            supported = json.flagAt("supported") ?: false,
            installed = json.flagAt("installed") ?: true,
            running = json.flagAt("running") ?: false,
            blocker = json.nonEmptyTrimmedAt("blocker"),
            installCommand = json.nonEmptyTrimmedAt("install_command"),
            lease = ScreenLease.parse(json.objectAt("lease")),
            profileKey = json.stringAt("profile_key"),
        )

        /**
         * A hermex-screen host: its desktop is always there, unless its facts say otherwise. iOS
         * builds this from a three-key object — `supported`, `running` and the lease — so
         * `installed` stays true and `profile_key` stays nil (`:81-86`).
         */
        fun host(json: JsonObject?): ScreenStatus = ScreenStatus(
            supported = true,
            installed = true,
            running = true,
            blocker = null,
            installCommand = null,
            lease = ScreenLease.parse(json.objectAt("lease")),
            profileKey = null,
            host = ScreenHostFacts.from(json),
        )

        /** Decodes one HTTP body; null when it is not a JSON object. Never throws. */
        fun parse(body: String?): ScreenStatus? = parseJsonObject(body)?.let(::from)
    }
}

/**
 * hermex-screen's `/status`, read tolerantly.
 *
 * Port of iOS `ScreenHostFacts` (`Features/Screen/ScreenSession.swift:57-79`).
 */
data class ScreenHostFacts(
    /** Why this host refuses, in the plugin's words: an unsupported platform, or Windows without its opt-in. */
    val refusal: String?,
    /** Why the driver can't do the job, in the plugin's words. */
    val driverProblem: String?,
    val lacksAccessibility: Boolean,
    val lacksScreenRecording: Boolean,
    val isLocked: Boolean,
    /** Whether keys typed from the phone can reach this host's lock screen. */
    val canUnlock: Boolean,
) {
    companion object {
        /**
         * Only an explicit `false` says a permission is missing: a driver that can't say is
         * reported as a driver problem instead (`:72-75`). `locked` and `locked_input` default to
         * false when absent.
         */
        fun from(json: JsonObject?): ScreenHostFacts = ScreenHostFacts(
            refusal = json.stringAt("refusal"),
            driverProblem = json.objectAt("driver").stringAt("problem"),
            lacksAccessibility = json.objectAt("permissions").flagAt("accessibility") == false,
            lacksScreenRecording = json.objectAt("permissions").flagAt("screen_recording") == false,
            isLocked = json.flagAt("locked") ?: false,
            canUnlock = json.flagAt("locked_input") ?: false,
        )
    }
}

/**
 * `display.observe`: a ticket for one stream, and the viewer id this gateway connection minted.
 *
 * Port of iOS `ScreenObservation` (`Features/Screen/ScreenSession.swift:98-103`).
 */
data class ScreenObservation(
    val ticket: String,
    val viewerId: String,
    val status: ScreenStatus,
) {
    companion object {
        /**
         * A bot's `display.observe` answer: `ticket` and `viewer_id`, each non-empty, over the
         * status fields. Null — iOS `BotFailure.unsupported` — when either is missing, blank or
         * not a string, so a screen never opens on a ticket the host didn't mint.
         */
        fun fromBot(json: JsonObject?): ScreenObservation? {
            val ticket = json.nonEmptyAt("ticket") ?: return null
            val viewerId = json.nonEmptyAt("viewer_id") ?: return null
            return ScreenObservation(ticket, viewerId, ScreenStatus.from(json))
        }

        /** The plugin's, which names its ticket `stream_ticket` (`:137-143`). */
        fun fromHost(json: JsonObject?): ScreenObservation? {
            val ticket = json.nonEmptyAt("stream_ticket") ?: return null
            val viewerId = json.nonEmptyAt("viewer_id") ?: return null
            return ScreenObservation(ticket, viewerId, ScreenStatus.host(json))
        }
    }
}

/**
 * A `display.*` call the host refused. Every failure is 5300; a refusal adds `data.code`, which
 * the caller reads first. With no code it is a state, such as a stopped screen. -32601 means the
 * host has no such method.
 *
 * Port of iOS `ScreenCallFailure` (`Features/Screen/ScreenSession.swift:20-28`), read from the
 * JSON-RPC error frame the way iOS `HermesGateway` does (`HermesGateway.swift:534-535`).
 */
data class ScreenCallFailure(
    val code: Int,
    val refusal: String?,
    /** The host's own words, which say why a start was refused. */
    val message: String?,
) {
    /** The host has no `display.*` methods at all; every screen on the connection leaves it off. */
    val isMethodMissing: Boolean get() = code == HermesCalls.ERROR_METHOD_NOT_FOUND

    /** 5300 with no refusal is a state, not a refusal: `observe` found no screen running. */
    val isStateWithoutRefusal: Boolean get() = code == HermesCalls.ERROR_DISPLAY && refusal == null

    companion object {
        /** The failure a JSON-RPC `error` object names; null when it carries no numeric code. */
        fun from(error: JsonObject?): ScreenCallFailure? {
            val code = error.intAt("code") ?: return null
            return ScreenCallFailure(
                code = code,
                refusal = error.objectAt("data").stringAt("code"),
                message = error.stringAt("message"),
            )
        }
    }
}

// The tolerant reads every model above shares. A key that is absent, null, or another JSON shape
// answers null, never an exception (AGENTS.md rule 3); the shape rules are iOS `BotJSON`
// (`Networking/Bots/BotProtocol.swift:29-37`), whose `text`/`flag` accept one type each.

/** One HTTP body as an object; null for a non-object or a body that isn't JSON at all. Never throws. */
internal fun parseJsonObject(body: String?): JsonObject? =
    body?.let { runCatching { HermesJson.parseToJsonElement(it) as? JsonObject }.getOrNull() }

/** The object at [key], or null for an absent key, a null, or any non-object. */
internal fun JsonObject?.objectAt(key: String): JsonObject? = this?.get(key) as? JsonObject

/** A string at [key]; a number, bool, null or object answers null, as iOS `text` does. */
internal fun JsonObject?.stringAt(key: String): String? {
    val primitive = this?.get(key) as? JsonPrimitive ?: return null
    if (primitive is JsonNull || !primitive.isString) return null
    return primitive.content
}

/** A bool at [key]; a string `"true"` answers null, as iOS `flag` does (strictly `.bool`). */
internal fun JsonObject?.flagAt(key: String): Boolean? {
    val primitive = this?.get(key) as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return primitive.booleanOrNull
}

/** A number at [key] that is a whole `Int`; anything else answers null, as iOS `integer` does. */
internal fun JsonObject?.intAt(key: String): Int? {
    val primitive = this?.get(key) as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    val number = primitive.content.toDoubleOrNull() ?: return null
    return if (number % 1.0 == 0.0 && number in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) {
        number.toInt()
    } else {
        null
    }
}

/** A string at [key] trimmed, with an all-whitespace one read as absent (iOS `nonEmptyTrimmed`). */
internal fun JsonObject?.nonEmptyTrimmedAt(key: String): String? =
    stringAt(key)?.trim()?.takeIf { it.isNotEmpty() }

/** A non-empty string at [key], untrimmed: `display.observe`'s ticket and viewer id. */
internal fun JsonObject?.nonEmptyAt(key: String): String? = stringAt(key)?.takeIf { it.isNotEmpty() }
