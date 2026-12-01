package com.uzairansar.hermex.transport

/**
 * Which sessions the socket is subscribed to, and why.
 *
 * A canonical host keeps a session alive across sockets, so the client owns the subscription:
 * the first consumer of a session sends `session.resume`, the last one to leave sends
 * `session.detach` with the id the host handed back (iOS `HermesCanonicalSubscriptions`).
 */
class HermesSubscriptionRegistry {
    private data class Key(val profile: String, val sessionId: String)

    private val consumers = mutableMapOf<String, MutableSet<Key>>()
    private val refCounts = mutableMapOf<Key, Int>()
    private val subscriptionIds = mutableMapOf<Key, String>()

    /** True when this acquire is the one that must send `session.resume`. */
    fun acquire(consumer: String, profile: String, sessionId: String): Boolean {
        val key = Key(profile, sessionId)
        consumers.getOrPut(consumer) { mutableSetOf() }.add(key)
        val previous = refCounts[key] ?: 0
        refCounts[key] = previous + 1
        return previous == 0
    }

    /** Records the id a resume answered with; detach is impossible without it. */
    fun noteSubscription(profile: String, sessionId: String, subscriptionId: String) {
        subscriptionIds[Key(profile, sessionId)] = subscriptionId
    }

    /**
     * Drops everything the consumer held and returns the detach params for sessions that lost
     * their last consumer, in the order they were acquired.
     */
    fun release(consumer: String): List<kotlinx.serialization.json.JsonObject> {
        val held = consumers.remove(consumer) ?: return emptyList()
        val detaches = mutableListOf<kotlinx.serialization.json.JsonObject>()
        for (key in held) {
            val remaining = (refCounts[key] ?: 1) - 1
            if (remaining > 0) {
                refCounts[key] = remaining
                continue
            }
            refCounts.remove(key)
            val subscriptionId = subscriptionIds.remove(key)
            if (subscriptionId != null) {
                detaches += HermesCalls.sessionDetach(key.profile, key.sessionId, subscriptionId)
            }
        }
        return detaches
    }

    fun subscribersOf(profile: String, sessionId: String): Int = refCounts[Key(profile, sessionId)] ?: 0

    fun clear() {
        consumers.clear()
        refCounts.clear()
        subscriptionIds.clear()
    }
}
