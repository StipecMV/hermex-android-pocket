package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.data.repository.textField
import com.uzairansar.hermex.data.transport.HostCallReply

/**
 * The composer's answer to a `config.set {key: "fast"}` attempt (#612, iOS
 * `BotChatControls.apply(.fast)`): null when the host accepted the mode, else the line to show.
 *
 * A host that refuses names why in its own JSON-RPC error message (`4002`
 * "fast mode is not available for this model"), so that wording reaches the composer rather than
 * the generic fallback. A 2.6.0.6 phone showed only "Could not switch Fast mode.".
 */
internal object FastModeSwitchPolicy {
    const val FALLBACK_MESSAGE = "Could not switch Fast mode."

    fun failureMessage(reply: HostCallReply, enabled: Boolean): String? = when (reply) {
        is HostCallReply.Replied -> {
            val result = reply.result
            val key = result.textField("key")
            val value = result.textField("value")
            val expected = if (enabled) "fast" else "normal"
            if ((key != null && key != "fast") || (value != null && value != expected)) FALLBACK_MESSAGE else null
        }

        is HostCallReply.Refused -> reply.message?.trim()?.takeIf { it.isNotEmpty() }
            ?: reply.detail?.trim()?.takeIf { it.isNotEmpty() }
            ?: reply.reason?.trim()?.takeIf { it.isNotEmpty() }
            ?: FALLBACK_MESSAGE

        HostCallReply.Uncertain -> FALLBACK_MESSAGE
    }
}
