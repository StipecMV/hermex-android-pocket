package com.uzairansar.hermex.push

/**
 * The durable journal of a preference change, as a pure model (iOS
 * `PushRegistrar.updatePreferences`, `Push/PushRegistrar.swift:263-309`, and the
 * reconciliation in `reregisterAllPairings`, lines 383-392).
 *
 * The journal is one bit on the stored pairing: [PushPairing.preferencesNeedSync]. It is
 * set before the relay is asked and cleared only once the stored pairing and the relay
 * agree. A crash, a closed screen or a failed rollback therefore leaves it set, and the
 * next reload or a successful re-registration finishes the transaction instead of turning
 * old values into a false confirmation.
 *
 * Kept pure and separate from [PushDeviceRegistrar] so the transaction's states are
 * assertable without a socket or a secret store.
 */
object PushPreferencesJournal {
    /** The state written before the relay is asked: the old values, marked pending. */
    fun pending(original: PushPairing): PushPairing = original.copy(preferencesNeedSync = true)

    /** The state stored once the relay accepted [preferences]. */
    fun accepted(original: PushPairing, preferences: PushPreferences): PushPairing =
        original.copy(preferences = preferences, preferencesNeedSync = false)

    /** The rollback written once the relay confirmed the old preferences again. */
    fun restored(original: PushPairing): PushPairing = original.copy(preferencesNeedSync = false)

    /**
     * What a successful re-registration (launch refresh or token rotation) leaves on disk:
     * the relay has just been sent this pairing's stored preferences, so the journal clears
     * (iOS `reregisterAllPairings`: `updated.preferencesNeedSync = nil`).
     */
    fun confirmed(pairing: PushPairing): PushPairing = pairing.copy(preferencesNeedSync = false)

    /** Whether a stored pairing still owes the relay a preference confirmation. */
    fun needsSync(pairing: PushPairing?): Boolean = pairing?.preferencesNeedSync == true
}
