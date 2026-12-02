package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.push.PushPairingEvent
import com.uzairansar.hermex.push.PushPairingState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The two runs the screen can confirm. */
enum class HermesPushRun { Enable, Disable }

/**
 * The whole view the connection screen has of push, as ADR-18 defines the boundary: the
 * state to draw and the machine events a tap produces. The token, the relay calls and the
 * only writes to `PushPairingStore` belong to the registrar in `push/` (#50); a screen that
 * held the store could un-pair a server through a read-modify-write it does not serialize.
 *
 * The state is `PushPairingState` because ADR-18 allows exactly that above `push/`; the UI
 * reads its status and the relay host for display and nothing else.
 */
interface HermesPushPairingSession {
    val state: StateFlow<PushPairingState>

    /** False when this build cannot mint a device token yet. */
    val deviceRegistrationAvailable: Boolean

    /** Applies one machine event. Persistence, when the state permits it, is the session's. */
    fun dispatch(event: PushPairingEvent)

    /**
     * Runs the enable or disable work, emitting each machine event as it lands. Only called
     * when [deviceRegistrationAvailable] is true, and only from a confirmed tap.
     */
    suspend fun provision(run: HermesPushRun, emit: (PushPairingEvent) -> Unit)

    /**
     * Stands in for the registrar until #50 lands it: no token, no host call, no store.
     * The policy then explains that this build cannot receive push instead of offering a
     * run that could not finish, and no screen state is ever persisted.
     */
    class Unavailable : HermesPushPairingSession {
        override val state: StateFlow<PushPairingState> =
            MutableStateFlow<PushPairingState>(PushPairingState.Unpaired).asStateFlow()

        override val deviceRegistrationAvailable: Boolean = false

        override fun dispatch(event: PushPairingEvent) {
            // Deliberately inert: without a device token the machine cannot reach `Paired`,
            // so a transition here would only produce a "Setting up…" that never ends.
        }

        override suspend fun provision(run: HermesPushRun, emit: (PushPairingEvent) -> Unit) = Unit
    }
}
