package com.uzairansar.hermex.ui.bots

/**
 * App-wide preview gate for Bot Mode (iOS `BotModeGate`, commit `2edc8166`). Default off so
 * unfinished Bot UI never ships through a hotfix. Not per-server: it hides screens, it is not
 * user data.
 *
 * iOS reads the flag from `UserDefaults` (`botMode.isEnabled`) and treats "never written" as
 * off; [isEnabled] is that read rule without an Android `Context`, so it stays unit-testable.
 * Android keeps the flag in `LocalSettingsRepository` under the same key.
 */
object BotModeGate {
    /** Storage key, identical to iOS, so the meaning survives a future data import. */
    const val StorageKey = "botMode.isEnabled"

    /** Missing or blank storage reads as off; a stored `true` stays on across launches. */
    fun isEnabled(storedValue: Boolean?): Boolean = storedValue == true

    /**
     * The session list shows the Bots screen only while the gate is on and the user picked
     * Bots. A stale pick (the flag was turned off while Bots was open) resolves to Sessions.
     */
    fun showsBotsInbox(isEnabled: Boolean, userPickedBots: Boolean): Boolean =
        isEnabled && userPickedBots
}
