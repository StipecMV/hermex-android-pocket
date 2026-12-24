package com.uzairansar.hermex.ui.bots

/**
 * App-wide Bot Mode switch (iOS `BotModeGate`, commit `2edc8166`). Bot Mode shipped in #566 S8
 * (#614), so it is **on** by default: only a stored `false` — the user turning the Settings
 * toggle off — hides the Bots screen and the Sessions/Bots switch. Not per-server: it hides
 * screens, it is not user data.
 *
 * iOS reads the flag from `UserDefaults` (`botMode.isEnabled`) and treats "never written" as
 * off; [isEnabled] is Android's default-on read rule without an Android `Context`, so it stays
 * unit-testable. Android keeps the flag in `LocalSettingsRepository` under the same key.
 */
object BotModeGate {
    /** Storage key, identical to iOS, so the meaning survives a future data import. */
    const val StorageKey = "botMode.isEnabled"

    /**
     * Missing storage reads as on (fresh install, upgrade); a stored `true` stays on across
     * launches and a stored `false` is the Settings opt-out.
     */
    fun isEnabled(storedValue: Boolean?): Boolean = storedValue != false

    /**
     * The session list shows the Bots screen only while the gate is on and the user picked
     * Bots. A stale pick (the flag was turned off while Bots was open) resolves to Sessions.
     */
    fun showsBotsInbox(isEnabled: Boolean, userPickedBots: Boolean): Boolean =
        isEnabled && userPickedBots
}
