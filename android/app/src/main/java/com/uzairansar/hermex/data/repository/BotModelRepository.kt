package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesProfileApplied
import com.uzairansar.hermex.transport.HermesProfileCalls
import com.uzairansar.hermex.transport.HermesProfileChanges
import com.uzairansar.hermex.transport.HermesProfileDetails
import kotlinx.serialization.json.JsonElement

/**
 * One host RPC the bot model sheet sends (iOS `BotTransport.call`, `BotProfileEditor.swift`).
 *
 * The same seam `MoveHostCalls` draws for Move: the repository owns the two call shapes
 * (`profiles.describe` / `profiles.configure`, merged in #166), and the transport only carries
 * one request to one answer. Production fills it from the app's host socket
 * (`com.uzairansar.hermex.data.transport.HermesSocketBotModelCalls`); a test fills it with a
 * scripted host. A socket that is not ready is [BotModelHostReply.Unsent], never a thrown
 * failure, so the sheet can say it could not reach the host instead of claiming a refusal.
 */
fun interface BotModelHost {
    suspend fun call(request: HermesHostRequest): BotModelHostReply

    /**
     * Releases whatever this host holds open — the app's socket, in production. A scripted host
     * has nothing to release. The screen that opened the sheet closes it once; the repository
     * never closes per call, because a load and its save share one socket (iOS
     * `BotProfileEditor.close()`).
     */
    fun close() {}
}

/** What one [BotModelHost.call] gave: an answer, the host's error, or nothing sent at all. */
sealed interface BotModelHostReply {
    data class Answered(val result: JsonElement?) : BotModelHostReply

    data class Failed(
        val code: Int?,
        val message: String?,
        val detail: String? = null,
    ) : BotModelHostReply

    /** No socket was open and ready to carry the call. */
    data object Unsent : BotModelHostReply
}

/** A `profiles.describe` read, as the editor needs it. */
sealed interface BotProfileRead {
    data class Loaded(val details: HermesProfileDetails) : BotProfileRead

    /** The host socket was not ready; nothing was read. */
    data object Unavailable : BotProfileRead

    /** The host answered an error, or named another Profile than the one asked for. */
    data class Refused(val message: String?) : BotProfileRead
}

/** A `profiles.configure` write, undecoded past what the host says landed. */
sealed interface BotModelWrite {
    /** The host answered; [applied] says per field what it wrote or wants confirmed. */
    data class Applied(val applied: HermesProfileApplied) : BotModelWrite

    /** The host socket was not ready; nothing was written. */
    data object Unavailable : BotModelWrite

    /** The host answered a JSON-RPC error. */
    data class Refused(val message: String?) : BotModelWrite
}

/** The two host calls a bot's Default Model needs. */
interface BotModelGateway {
    suspend fun describe(profileName: String): BotProfileRead

    suspend fun configure(changes: HermesProfileChanges): BotModelWrite

    /** Releases the host behind this gateway; the screen calls it when the sheet goes away. */
    fun close() {}
}

/**
 * The bot model sheet's data layer: `profiles.describe` to read the current pair and
 * `profiles.configure` to write a new one (iOS `BotProfileEditor.load` / `save`).
 *
 * Nothing is cached or persisted here. The Profile lives on the host, so the only durable
 * record of a bot's Default Model is the host's own answer; a missing socket degrades to
 * [BotProfileRead.Unavailable] / [BotModelWrite.Unavailable] and never to a local guess.
 */
class BotModelRepository(
    private val host: BotModelHost?,
) : BotModelGateway {

    /** Reads the Profile's current model pair, or says why it could not. */
    override suspend fun describe(profileName: String): BotProfileRead {
        val call = host ?: return BotProfileRead.Unavailable
        if (profileName.isBlank()) return BotProfileRead.Refused(null)
        return when (val reply = call.call(HermesProfileCalls.describeRequest(profileName))) {
            is BotModelHostReply.Answered -> {
                // A host that names another Profile yields null, never a draft written to the
                // wrong bot (`decodeDetails`' documented rule).
                val details = HermesProfileCalls.decodeDetails(reply.result, expectedName = profileName)
                if (details == null) BotProfileRead.Refused(null) else BotProfileRead.Loaded(details)
            }

            is BotModelHostReply.Failed -> BotProfileRead.Refused(reply.words())

            BotModelHostReply.Unsent -> BotProfileRead.Unavailable
        }
    }

    /**
     * Writes [changes]. The request body is built by the transport layer, so this only guards
     * the one invariant the app must never violate: a write that would blank an untouched
     * field or carry a confirmation without a model never leaves.
     */
    override suspend fun configure(changes: HermesProfileChanges): BotModelWrite {
        val call = host ?: return BotModelWrite.Unavailable
        if (!changes.isAdmissible) return BotModelWrite.Refused(null)
        return when (val reply = call.call(HermesProfileCalls.configureRequest(changes))) {
            is BotModelHostReply.Answered -> BotModelWrite.Applied(HermesProfileCalls.decodeApplied(reply.result))
            is BotModelHostReply.Failed -> BotModelWrite.Refused(reply.words())
            BotModelHostReply.Unsent -> BotModelWrite.Unavailable
        }
    }

    /** Releases the socket the sheet opened (iOS `BotProfileEditor.close()`). */
    override fun close() {
        host?.close()
    }
}

private fun BotModelHostReply.Failed.words(): String? =
    detail?.trim()?.takeIf { it.isNotEmpty() } ?: message?.trim()?.takeIf { it.isNotEmpty() }
