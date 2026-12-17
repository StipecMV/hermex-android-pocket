package com.uzairansar.hermex.core.network

import com.uzairansar.hermex.core.model.HermesUpdateCheck
import com.uzairansar.hermex.core.model.HermesUpdateOffer
import com.uzairansar.hermex.core.model.HermesUpdateOutcome
import com.uzairansar.hermex.core.model.HermesUpdateReceipt
import com.uzairansar.hermex.core.model.HermesUpdateStart
import com.uzairansar.hermex.core.model.HermesUpdateStatus
import com.uzairansar.hermex.core.model.HermesUpdateWait
import com.uzairansar.hermex.core.model.HermesUpdateWork
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.floor

/**
 * Settings' update reads on one Hermes host (#211): the host's update check, `hermes update`
 * started from the phone, and the reads that follow it through the dashboard's restart. Mirrors
 * iOS `Networking/Hermes/HermesUpdateClient.swift`; every reply decodes tolerantly, so a field
 * the host omits or renames reads as unknown rather than failing the screen.
 *
 * The interface exists so the screen's model can be tested on its own answers; the app builds
 * [HermesUpdateClient] over the connection's [HermesApiClient].
 */
interface HermesUpdateHost {
    suspend fun check(force: Boolean): HermesUpdateCheck

    /**
     * Starts the update, or joins the one already running. The host refuses an install that
     * can't update itself in place with 200 and `ok: false`; any other status throws.
     */
    suspend fun start(): HermesUpdateStart

    /** `POST api/hermes/update/cancel`: cancels the waiting run named by [actionID]. */
    suspend fun cancel(actionID: String?)

    /** `POST api/hermes/update {escalate: true}`: forces the waiting run now; true when forced. */
    suspend fun force(actionID: String?): Boolean

    /** The update action's status. A host without the action answers 404, thrown as [ApiError.Http]. */
    suspend fun status(): HermesUpdateStatus

    /** The latest receipt's summary, or null when no update has run (404). */
    suspend fun receipt(): HermesUpdateReceipt?

    /**
     * The release the running dashboard reports, read without signing in; null when it answers
     * without one. Throws when it doesn't answer.
     */
    suspend fun health(): String?
}

class HermesUpdateClient(private val api: HermesApiClient) : HermesUpdateHost {
    override suspend fun check(force: Boolean): HermesUpdateCheck = decodeHermesUpdateCheck(api.hermesUpdateCheckBody(force))

    override suspend fun start(): HermesUpdateStart = decodeHermesUpdateStart(api.hermesUpdateStartBody())

    override suspend fun cancel(actionID: String?) {
        api.hermesUpdateCancelBody(actionID)
    }

    override suspend fun force(actionID: String?): Boolean {
        val body = api.hermesUpdateForceBody(actionID)
        val json = runCatching { HermesJson.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return false
        return (json["forced"] as? JsonPrimitive)?.booleanOrNull == true
    }

    override suspend fun status(): HermesUpdateStatus = decodeHermesUpdateStatus(api.hermesUpdateStatusBody())

    override suspend fun receipt(): HermesUpdateReceipt? = try {
        decodeHermesUpdateReceiptEnvelope(api.hermesUpdateReceiptBody())
    } catch (error: ApiError.Http) {
        if (error.statusCode == 404) null else throw error
    }

    override suspend fun health(): String? = decodeHermesHealth(api.publicHealthBody())
}

private inline fun <reified Reply> decodeHermesReply(body: String): Reply = try {
    HermesJson.decodeFromString<Reply>(body)
} catch (error: Throwable) {
    throw ApiError.Decoding(error)
}

internal fun decodeHermesUpdateCheck(body: String): HermesUpdateCheck {
    val json = decodeHermesReply<HermesUpdateCheckJson>(body)
    val offered = when {
        json.rollbackTo != null -> HermesUpdateOffer.MoveBack
        json.held != null -> HermesUpdateOffer.Held
        json.updateAvailable == true -> HermesUpdateOffer.Update
        else -> HermesUpdateOffer.Nothing
    }
    return HermesUpdateCheck(
        installMethod = json.installMethod,
        currentVersion = json.currentVersion,
        behind = json.behind,
        updateAvailable = json.updateAvailable == true,
        canApply = json.canApply == true,
        updateCommand = json.updateCommand,
        message = json.message,
        offer = offered,
    )
}

internal fun decodeHermesUpdateStart(body: String): HermesUpdateStart {
    val json = decodeHermesReply<HermesUpdateStartJson>(body)
    return if (json.ok == true) {
        HermesUpdateStart.Started(json.pid)
    } else {
        HermesUpdateStart.Refused(error = json.error, message = json.message, command = json.updateCommand)
    }
}

internal fun decodeHermesUpdateStatus(body: String): HermesUpdateStatus {
    val json = decodeHermesReply<HermesUpdateStatusJson>(body)
    return HermesUpdateStatus(
        running = json.running == true,
        exitCode = json.exitCode,
        pid = json.pid,
        lines = json.lines.orEmpty().mapNotNull { element -> (element as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull },
        receipt = json.receipt?.toModel(),
        wait = decodeHermesUpdateWait(json),
    )
}

private fun decodeHermesUpdateWait(json: HermesUpdateStatusJson): HermesUpdateWait? {
    val waiting = json.waitingForIdle ?: return null
    return HermesUpdateWait(
        actionID = json.actionID,
        isWaiting = waiting,
        secondsLeft = json.waitRemainingS,
        canCancel = json.canCancel == true,
        isCancelling = json.cancelling == true,
        isCancelled = json.cancelled == true,
        work = json.activeWork.orEmpty().mapNotNull(::decodeHermesUpdateWork),
    )
}

private fun decodeHermesUpdateWork(element: JsonElement): HermesUpdateWork? {
    val json = element as? JsonObject ?: return null
    fun text(key: String): String? =
        (json[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    fun flag(key: String): Boolean? = (json[key] as? JsonPrimitive)?.booleanOrNull
    fun seconds(key: String): Int? =
        (json[key] as? JsonPrimitive)?.doubleOrNull?.let { floor(it).toInt() }
    return HermesUpdateWork(
        kind = text("kind"),
        title = text("title"),
        sessionID = text("session_id"),
        profile = text("profile"),
        currentTool = text("current_tool"),
        elapsedSeconds = seconds("elapsed_s"),
        waitsForUser = flag("waiting_for_user") == true,
    )
}

internal fun decodeHermesUpdateReceiptEnvelope(body: String): HermesUpdateReceipt? {
    val json = decodeHermesReply<HermesUpdateReceiptEnvelopeJson>(body)
    return (json.summary ?: json.receipt)?.toModel()
}

internal fun decodeHermesHealth(body: String): String? = decodeHermesReply<HermesHealthJson>(body).version

@Serializable
private data class HermesUpdateCheckJson(
    @SerialName("install_method") val installMethod: String? = null,
    @SerialName("current_version") val currentVersion: String? = null,
    val behind: Int? = null,
    @SerialName("update_available") val updateAvailable: Boolean? = null,
    @SerialName("can_apply") val canApply: Boolean? = null,
    @SerialName("update_command") val updateCommand: String? = null,
    val message: String? = null,
    @SerialName("rollback_to") val rollbackTo: String? = null,
    val held: String? = null,
)

@Serializable
private data class HermesUpdateStartJson(
    val ok: Boolean? = null,
    val error: String? = null,
    val message: String? = null,
    @SerialName("update_command") val updateCommand: String? = null,
    val pid: Int? = null,
)

@Serializable
private data class HermesUpdateStatusJson(
    val running: Boolean? = null,
    @SerialName("exit_code") val exitCode: Int? = null,
    val pid: Int? = null,
    val lines: List<JsonElement>? = null,
    val receipt: HermesUpdateReceiptJson? = null,
    @SerialName("action_id") val actionID: String? = null,
    @SerialName("waiting_for_idle") val waitingForIdle: Boolean? = null,
    @SerialName("wait_remaining_s") val waitRemainingS: Int? = null,
    @SerialName("can_cancel") val canCancel: Boolean? = null,
    val cancelling: Boolean? = null,
    val cancelled: Boolean? = null,
    @SerialName("active_work") val activeWork: List<JsonElement>? = null,
)

@Serializable
private data class HermesUpdateReceiptEnvelopeJson(
    val summary: HermesUpdateReceiptJson? = null,
    val receipt: HermesUpdateReceiptJson? = null,
)

@Serializable
private data class HermesUpdateReceiptJson(
    val outcome: String? = null,
    @SerialName("started_at") val startedAt: String? = null,
    @SerialName("post_version") val postVersion: String? = null,
    @SerialName("post_update") val postUpdate: HermesUpdatePostJson? = null,
) {
    fun toModel(): HermesUpdateReceipt = HermesUpdateReceipt(
        outcome = outcome?.let(HermesUpdateOutcome::from),
        startedAt = startedAt,
        postVersion = postVersion ?: postUpdate?.version,
    )
}

@Serializable
private data class HermesUpdatePostJson(val version: String? = null)

@Serializable
private data class HermesHealthJson(val version: String? = null)
