package com.uzairansar.hermex.ui.chat

/**
 * A request the host withdrew while it was on screen, and why (iOS `BotRequestWithdrawal`,
 * `BotPendingRequest.swift:596-680`, shown by `BotRequestWithdrawalNote` at
 * `ChatTranscriptView.swift:526-528`).
 *
 * Only the family and the host's reason are kept: nothing the request carried outlives
 * its card, and the note is never cached.
 */
data class RequestWithdrawal(
    val family: Family,
    val reason: Reason,
) {
    /** Which card was withdrawn, told apart by its server-request method. */
    enum class Family {
        Approval,
        Question,

        /** sudo, secret and the password-manager prompts. */
        Other,
        ;

        companion object {
            /**
             * Null for the Desktop renderer's own tasks: their card already says the bot
             * carries on without them, so their withdrawal is silent.
             */
            fun fromMethod(method: String): Family? = when (method) {
                "approval" -> Approval
                "clarify" -> Question
                "tour", "terminal.read", "window.read", "preview.read", "preview.act" -> null
                else -> Other
            }
        }
    }

    /** Why the host withdrew it, from `request.cancel`'s `reason`. */
    enum class Reason {
        Timeout,

        /** `interrupted` or `session_closed`: the work stopped. */
        Stopped,
        Shutdown,

        /** Any other wording; approval callers may pass their own. */
        Other,
        ;

        companion object {
            /**
             * Null for `resolved`, an answer given on another surface, and for a cancel
             * that gives no reason: either way silence is the honest note.
             */
            fun fromWire(reason: String?): Reason? =
                when (reason?.trim().orEmpty()) {
                    "", "resolved" -> null
                    "timeout" -> Timeout
                    "interrupted", "session_closed" -> Stopped
                    "shutdown" -> Shutdown
                    else -> Other
                }
        }
    }

    /**
     * One whole sentence per family and reason, so every language translates it intact.
     * The English text is the localization catalogue's key.
     */
    val message: String
        get() = when (family) {
            Family.Approval -> when (reason) {
                Reason.Timeout -> "Approval timed out, so it didn't run."
                Reason.Stopped -> "Approval withdrawn because the work stopped."
                Reason.Shutdown -> "Approval withdrawn because Hermes shut down."
                Reason.Other -> "Approval withdrawn."
            }

            Family.Question -> when (reason) {
                Reason.Timeout -> "Question timed out. The bot carried on without an answer."
                Reason.Stopped -> "Question withdrawn because the work stopped."
                Reason.Shutdown -> "Question withdrawn because Hermes shut down."
                Reason.Other -> "Question withdrawn."
            }

            Family.Other -> when (reason) {
                Reason.Timeout -> "Request timed out. The bot carried on without it."
                Reason.Stopped -> "Request withdrawn because the work stopped."
                Reason.Shutdown -> "Request withdrawn because Hermes shut down."
                Reason.Other -> "Request withdrawn."
            }
        }

    /** The iOS SF Symbol's glyph: a timed-out request reads as the clock it ran out on. */
    val symbol: String
        get() = if (reason == Reason.Timeout) "\u25f7" else "\u2298"

    companion object {
        /** Nil when this withdrawal leaves no note. */
        fun from(method: String, reason: String?): RequestWithdrawal? {
            val family = Family.fromMethod(method) ?: return null
            val parsed = Reason.fromWire(reason) ?: return null
            return RequestWithdrawal(family, parsed)
        }
    }
}
