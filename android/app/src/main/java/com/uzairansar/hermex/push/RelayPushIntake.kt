package com.uzairansar.hermex.push

/**
 * Why one relay `data` map did not become a notification.
 *
 * A reason names a decision, never content: no reason carries a session id, a sealed blob or
 * any decrypted text, so a decision can be put in a bug report as it stands.
 */
enum class RelayPushDropReason {
    /** The map has no usable `install_hash`, so no server could be held responsible for it. */
    NoInstallHash,

    /** No stored pairing hashes to the install the payload names — an unknown server. */
    UnknownInstall,

    /** The pairing that names it exists, but push is off for that server. */
    PairingDisabled,

    /** The payload names no session a tap could open. */
    UnusablePayload,

    /**
     * The conversation the push is about is on screen, the server has presence suppression on,
     * and the push asks nothing of the user (#378, iOS `PushPresence`).
     */
    PresenceSuppressed,

    /** The sink could not draw the banner; nothing was posted. */
    SinkFailed,
}

/**
 * What the intake did with one payload: drew exactly one notification, or dropped it with a
 * reason. The decision is returned rather than logged, so the caller decides what a drop
 * means (a messaging service has no UI to report to, a test asserts on it).
 */
sealed interface RelayPushIntakeDecision {
    /**
     * A banner was posted for [serverKey], and its tap deep-links to [destination]. The
     * destination is what [RelayPushTap] resolved, so a caller can assert the route without
     * reading the notification.
     */
    data class Notified(
        val serverKey: String,
        val destination: RelayPushDestination,
    ) : RelayPushIntakeDecision

    data class Dropped(val reason: RelayPushDropReason) : RelayPushIntakeDecision
}

/**
 * The pairing one `install_hash` names, and whether push is currently on for its server.
 *
 * `enabled` is separate from the pairing because a stored document and a live subscription
 * are not the same fact: a caller that keeps a per-server toggle can report the toggle here
 * without deleting the keys, and the intake then refuses to draw anything for that server.
 */
data class RelayPushPairingMatch(
    val serverKey: String,
    val pairing: PushPairing,
    val enabled: Boolean,
) {
    /** Never prints either key: [PushPairing.toString] already redacts them. */
    override fun toString(): String =
        "RelayPushPairingMatch(serverKey=$serverKey, enabled=$enabled, pairing=$pairing)"

    companion object {
        /** A stored pairing that push is on for. */
        fun enabled(serverKey: String, pairing: PushPairing): RelayPushPairingMatch =
            RelayPushPairingMatch(serverKey, pairing, enabled = true)
    }
}

/**
 * Resolves an `install_hash` to the one pairing it names (iOS
 * `PushPreview.candidates(for:)`). An interface rather than a map so the intake does not
 * need [PushPairingStore], `SecretStore` or Android, and so the "is push on for this server"
 * answer can come from wherever the app keeps it.
 */
fun interface RelayPushPairingLookup {
    /** Null when this install holds no pairing for [installHash]. */
    fun match(installHash: String): RelayPushPairingMatch?

    companion object {
        /**
         * Looks a payload up in the stored pairings — the production wiring.
         *
         * Two configured servers may reach the same host and so share one install key (a LAN
         * and a tunnel address, say). [activeServerKey] wins when it is one of them, otherwise
         * the first by server key, exactly as [RelayPushTap] resolves a tap, so the banner and
         * its tap can never name different servers.
         *
         * [isEnabled] defaults to "every stored pairing is on", which is what
         * [PushPairingStore] guarantees: turning push off removes the document. A caller that
         * keeps a toggle elsewhere passes it in.
         */
        fun of(
            pairings: () -> Map<String, PushPairing>,
            activeServerKey: () -> String? = { null },
            isEnabled: (String, PushPairing) -> Boolean = { _, _ -> true },
        ): RelayPushPairingLookup = RelayPushPairingLookup { installHash ->
            if (installHash.isBlank()) return@RelayPushPairingLookup null
            val active = activeServerKey()
            pairings().entries
                .asSequence()
                .filter { (_, pairing) ->
                    pairing.hasWellFormedInstallKey &&
                        PushInstallHash.of(pairing.installKey) == installHash
                }
                .sortedWith(compareBy({ if (it.key == active) 0 else 1 }, { it.key }))
                .firstOrNull()
                ?.let { (serverKey, pairing) ->
                    RelayPushPairingMatch(serverKey, pairing, isEnabled(serverKey, pairing))
                }
        }
    }
}

/**
 * Draws one relay payload. Implemented by [AndroidRelayPushNotificationSink] in the app and by
 * a recorder in tests, so the intake can be asserted on the JVM.
 */
fun interface RelayPushNotificationSink {
    fun post(data: Map<String, String>)
}

/**
 * The delivery path a messaging service calls: one relay `data` map in, one typed decision
 * out, at most one notification drawn.
 *
 * This is the missing piece [`docs/porting/push-relay.md`] described — nothing received a
 * payload before it. The class is intentionally Android-free and side-effect-free apart from
 * the [sink] call, so the rules that decide whether a banner is allowed are unit-tested
 * without Firebase, a device or a network:
 *
 *  - **No pairing, no banner.** A payload is drawn only for the pairing whose
 *    `sha256(install_key)` matches its `install_hash`; an unknown hash is dropped, so a push
 *    addressed to another install never reaches this phone's screen.
 *  - **A disabled pairing, no banner.** A pairing that exists but is off for its server is
 *    dropped before anything is decrypted.
 *  - **Tolerant decoding.** Every field of the relay's map is optional; a blank, absent or
 *    hostile map produces a [RelayPushIntakeDecision.Dropped], never an exception. The lookup
 *    itself is guarded too, so a broken secure store cannot crash the messaging callback.
 *  - **Nothing is logged.** There is no logging here at all, and neither a decision nor a
 *    drop reason prints the sealed blob or the plaintext it would open to.
 *  - **The tap is [RelayPushTap]'s.** The destination the decision reports is resolved by
 *    [RelayPushTap], and the Android sink builds the same URI, so a tap lands on the session
 *    the payload named, on the server that sent it.
 *
 * The banner itself (title, body, notification id) is chosen by
 * [AndroidRelayPushNotificationSink]/[RelayPushContent]; this class only decides whether it may
 * be drawn once.
 */
class RelayPushIntake(
    private val lookup: RelayPushPairingLookup,
    private val sink: RelayPushNotificationSink,
    private val activeServerKey: () -> String? = { null },
    /**
     * The conversation on screen (iOS `PushPresence.shared.viewer`); the default reports none,
     * so the suppression rule only applies where a chat screen has entered one (#378).
     */
    private val presenceViewer: () -> PushPresence.Viewer? = { null },
) {
    /**
     * Handles the relay's `data` map. Safe to call on the messaging service's background
     * thread: it touches no disk and posts through the sink, which returns immediately.
     */
    fun receive(data: Map<String, String>): RelayPushIntakeDecision {
        val payload = runCatching { RelayPushPayload.fromData(data) }.getOrNull()
            ?: return RelayPushIntakeDecision.Dropped(RelayPushDropReason.UnusablePayload)

        val installHash = payload.installHash
            ?: return RelayPushIntakeDecision.Dropped(RelayPushDropReason.NoInstallHash)

        // A store that cannot be read is an unknown install, not a crash in the callback.
        val match = runCatching { lookup.match(installHash) }.getOrNull()
            ?: return RelayPushIntakeDecision.Dropped(RelayPushDropReason.UnknownInstall)

        if (!match.enabled) {
            return RelayPushIntakeDecision.Dropped(RelayPushDropReason.PairingDisabled)
        }
        if (!payload.routesToSession) {
            return RelayPushIntakeDecision.Dropped(RelayPushDropReason.UnusablePayload)
        }
        // The conversation on screen, with presence suppression on for its server and a kind that
        // asks nothing of the user, shows no banner (iOS `PushPresence.presentation`, #378).
        if (PushPresence.suppressesBanner(payload, presenceViewer(), match)) {
            return RelayPushIntakeDecision.Dropped(RelayPushDropReason.PresenceSuppressed)
        }

        // Resolved here so the decision states the route the tap will take; the sink resolves
        // the same destination again from the same payload and pairing.
        val destination = RelayPushTap.destination(
            payload = payload,
            pairings = mapOf(match.serverKey to match.pairing),
            activeServerKey = activeServerKey(),
        ) ?: return RelayPushIntakeDecision.Dropped(RelayPushDropReason.UnusablePayload)

        val posted = runCatching { sink.post(data) }.isSuccess
        return if (posted) {
            RelayPushIntakeDecision.Notified(match.serverKey, destination)
        } else {
            RelayPushIntakeDecision.Dropped(RelayPushDropReason.SinkFailed)
        }
    }

    companion object {
        /** Production-shaped wiring from the stored pairings; the sink stays the caller's. */
        fun of(
            store: PushPairingStore,
            sink: RelayPushNotificationSink,
            activeServerKey: () -> String? = { null },
            presenceViewer: () -> PushPresence.Viewer? = { null },
        ): RelayPushIntake = RelayPushIntake(
            lookup = RelayPushPairingLookup.of({ store.all() }, activeServerKey),
            sink = sink,
            activeServerKey = activeServerKey,
            presenceViewer = presenceViewer,
        )
    }
}
