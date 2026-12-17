package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.ui.bots.int
import com.uzairansar.hermex.ui.bots.text
import kotlinx.serialization.json.JsonObject

/**
 * The host's out-of-band notices on a Hermes session (iOS `HermesHostNotices`, #1746):
 * `notification.show` and `notification.clear`, which credits, a slow agent start, a dropped
 * model switch, the low-disk question, a plugin's `post_message` and `/login`'s sign-in link
 * arrive as. They are about the session, not messages in it: never a transcript row, an error
 * line or a haptic. The chat shows the newest above the composer.
 *
 * Notices are kept by the host's `key`, else its `id`, newest last; a show with a known key
 * replaces that notice in place, and `notification.clear` withdraws it. A `ttl` notice is shown
 * only from a live frame, so a replay never brings back an expired one, and hides after its
 * `ttl_ms` with one scheduled task. Every other kind stays until cleared or dismissed, from a
 * replay too. A dismissed key stays hidden until the host shows it with new text. Everything is
 * in memory: leaving the chat drops it and cancels its timers.
 */
class HermesHostNotices(
    private val scheduleExpiry: (Long, () -> Unit) -> NoticeExpiryHandle = { _, _ -> NoticeExpiryHandle {} },
) {
    data class Notice(
        /** The host's `key`, else its `id`; a local one when it sent neither. */
        val id: String,
        val text: String,
        val level: Level,
        /** The full text behind a short `text` (the low-disk question), shown on a tap. */
        val detail: String?,
        /** Tells this show from a later one with the same key, so an old timer never hides it. */
        internal val serial: Int,
    ) {
        enum class Level { Info, Warning, Error, Success }
    }

    /** Newest last. */
    private val _notices = mutableListOf<Notice>()
    val notices: List<Notice> get() = _notices

    /** The notice the chat shows: the newest. */
    val shown: Notice? get() = _notices.lastOrNull()

    /** How many notices wait behind [shown]. */
    val waitingCount: Int get() = (_notices.size - 1).coerceAtLeast(0)

    private val expiries = mutableMapOf<String, NoticeExpiryHandle>()

    /** The text each dismissed key had; the same text shown again stays hidden. */
    private val dismissed = mutableMapOf<String, String>()
    private var serial = 0
    private var localID = 0

    /**
     * One of the session's frames, live (as it happened) or from a replay: applies it when it is
     * a `notification.show` or `notification.clear`, and says whether it was one.
     */
    fun receive(type: String, payload: JsonObject, live: Boolean): Boolean {
        when (type) {
            "notification.show" -> show(payload, live = live)
            "notification.clear" -> clear(payload)
            else -> return false
        }
        return true
    }

    private fun show(payload: JsonObject, live: Boolean) {
        val text = payload.text("text")?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val expires = payload.text("kind") == "ttl"
        // A replay never brings back a notice that already expired.
        if (!live && expires) return
        val id = nonEmpty(payload, "key")
            ?: nonEmpty(payload, "id")
            ?: "local-${++localID}"
        if (dismissed[id] == text) return
        dismissed.remove(id)
        expiries.remove(id)?.cancel()
        serial += 1
        val notice = Notice(
            id = id,
            text = text,
            level = level(payload.text("level")),
            detail = nonEmpty(payload, "detail"),
            serial = serial,
        )
        val index = _notices.indexOfFirst { it.id == id }
        if (index >= 0) _notices[index] = notice else _notices += notice
        if (expires) {
            val milliseconds = payload.int("ttl_ms") ?: 0
            if (milliseconds > 0) {
                val expectedSerial = notice.serial
                expiries[id] = scheduleExpiry(milliseconds.toLong()) { expire(id, expectedSerial) }
            }
        }
    }

    /** One `notification.clear` payload: the host withdrew the notice with its `key`. */
    private fun clear(payload: JsonObject) {
        val key = nonEmpty(payload, "key") ?: return
        dismissed.remove(key)
        remove(key)
    }

    /** The user closed [notice]: its key stays hidden until the host shows it with new text. */
    fun dismiss(notice: Notice) {
        dismissed[notice.id] = notice.text
        remove(notice.id)
    }

    /** Drops every notice, for a chat that now shows another session or runtime. */
    fun removeAll() {
        expiries.values.forEach { it.cancel() }
        expiries.clear()
        dismissed.clear()
        _notices.clear()
    }

    private fun expire(id: String, expectedSerial: Int) {
        if (_notices.firstOrNull { it.id == id }?.serial != expectedSerial) return
        remove(id)
    }

    private fun remove(id: String) {
        expiries.remove(id)?.cancel()
        val index = _notices.indexOfFirst { it.id == id }
        if (index >= 0) _notices.removeAt(index)
    }

    private fun nonEmpty(payload: JsonObject, key: String): String? =
        payload.text(key)?.takeIf { it.isNotEmpty() }

    private fun level(value: String?): Notice.Level = when (value) {
        "warn" -> Notice.Level.Warning
        "error" -> Notice.Level.Error
        "success" -> Notice.Level.Success
        else -> Notice.Level.Info
    }
}

fun interface NoticeExpiryHandle {
    fun cancel()
}
