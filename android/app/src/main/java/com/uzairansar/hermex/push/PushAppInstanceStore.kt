package com.uzairansar.hermex.push

import com.uzairansar.hermex.data.secure.SecretStore

/**
 * The app instance id this install registers under, minted once and then read back.
 *
 * It lives in [SecretStore] — the same Keystore-encrypted document store the pairing uses —
 * rather than in plain preferences. Not because the id is a secret (it is not), but because
 * it is only ever read beside the relay credential and giving it a second, unencrypted
 * home would make "nothing about push is in plain prefs" untrue.
 *
 * A value that is not 32 lowercase hex characters (an older format, or a truncated write)
 * is replaced rather than trusted: a malformed instance id would make every registration
 * look like a different device.
 */
class PushAppInstanceStore(private val secrets: SecretStore) {
    @Synchronized
    fun appInstanceId(): String {
        val stored = secrets.getString(STORAGE_KEY)?.trim()
        if (stored != null && PushAppInstance.isWellFormed(stored)) return stored

        val minted = PushAppInstance.mint()
        secrets.putString(STORAGE_KEY, minted)
        return minted
    }

    companion object {
        const val STORAGE_KEY = "push.app_instance_id"
    }
}
