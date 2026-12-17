package com.uzairansar.hermex.push

/**
 * The conversation on screen, and what a relay push may show while the app is open
 * (iOS `PushPresence`, `PushNotificationRouter.swift:206-257`, #566/#378).
 *
 * Chat screens report themselves through [enter]/[leave]; [RelayPushIntake] asks
 * [suppressesBanner] when a payload arrives, so a reply to the conversation the user is
 * already reading does not also draw a banner. The class is Android-free: [locked] is the one
 * Android fact it needs — the app lock hiding the screen so its chat's banners still show
 * (iOS `AppLock.shared.isLocked`, #885). Production binds it to the container's lock with
 * [bindLock]; the default never locks.
 */
class PushPresence(
    private val locked: () -> Boolean = { false },
) {
    /**
     * What a chat screen holds while it shows a conversation: only the screen that entered can
     * clear it, so an old chat disappearing after its replacement appeared — even one for the
     * same conversation — leaves the new one on record (iOS `leave(owner:)`).
     */
    data class Viewer(
        /** The normalized server key of the chat, as [PushPairingStore] keeps it. */
        val serverKey: String,
        /**
         * The session pushes report under: a webui session's own ID, or a Hermes session's
         * current stored key — the `session_id` every hook sends (iOS `ChatViewModel.pushPresence`).
         */
        val sessionId: String,
    )

    private var entry: Pair<Any, Viewer>? = null
    private var lockProvider: (() -> Boolean)? = null

    /** Production binds the app-wide lock after the container exists (HermexApplication). */
    fun bindLock(provider: () -> Boolean) {
        lockProvider = provider
    }

    /** None while the app lock hides the screen, so its chat's banners still show. */
    val viewer: Viewer?
        get() = if ((lockProvider ?: locked)()) null else entry?.second

    /** Records [viewer] as the conversation on screen, owned by [owner]. */
    fun enter(viewer: Viewer, owner: Any) {
        entry = owner to viewer
    }

    /** Clears the record only when [owner] is the screen that entered it. */
    fun leave(owner: Any) {
        if (entry?.first === owner) entry = null
    }

    companion object {
        /** Kinds that ask something of the user. They show even over their own conversation. */
        val attentionKinds: Set<String> = setOf("approval", "clarify", "input", "turn_error")

        /** The app's one presence: chat screens enter and leave it, the intake reads it. */
        val shared: PushPresence = PushPresence()

        /**
         * Whether a relay payload is kept from drawing a banner because the conversation it is
         * about is on screen: the viewer is that conversation's session on the server that sent
         * the push, that server has presence suppression on, and the payload asks nothing of the
         * user ([attentionKinds]). Anything else shows. Mirrors the viewer branch of iOS
         * `PushPresence.presentation` (`PushNotificationRouter.swift:245-257`) for the part the
         * intake applies after it has already matched the pairing.
         */
        fun suppressesBanner(
            payload: RelayPushPayload,
            viewer: Viewer?,
            match: RelayPushPairingMatch,
        ): Boolean {
            if (viewer == null) return false
            if (viewer.serverKey != match.serverKey) return false
            if (viewer.sessionId != payload.sessionId) return false
            if (!match.pairing.preferences.presenceSuppression) return false
            return payload.kind !in attentionKinds
        }
    }
}
