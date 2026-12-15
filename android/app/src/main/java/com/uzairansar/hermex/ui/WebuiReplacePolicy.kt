package com.uzairansar.hermex.ui

import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.data.repository.AuthRepository
import com.uzairansar.hermex.data.secure.ServerAccount

/**
 * Replacing a saved webui server with a Hermes dashboard at the same address (iOS
 * `OnboardingViewModel.addHermesServer`'s saved check and `AuthManager.replaceWebuiServer`,
 * #1027 / f56f4df8): Connect in onboarding and Add in Settings stop on a dashboard whose
 * address already has a saved webui server, offer Replace…, and only the confirmed Replace
 * swaps the servers. A saved Hermes dashboard keeps "This server is already configured." and
 * is never offered for replacement.
 *
 * Pure so both forms share the rule and it is JVM-testable.
 */
object WebuiReplacePolicy {
    /** iOS `String(localized: "A webui server is saved at this address.")`. */
    const val OfferMessage = "A webui server is saved at this address."

    /** iOS `String(localized: "This server is already configured.")`. */
    const val AlreadyConfiguredMessage = "This server is already configured."

    /**
     * The saved server [typedAddress] names, by the address as [AuthRepository.normalizeServerUrl]
     * normalizes it — the registry's id (`servers.first { $0.id == address.absoluteString }`).
     */
    fun savedServer(typedAddress: String, servers: List<ServerAccount>): ServerAccount? {
        if (typedAddress.isBlank()) return null
        val id = runCatching { AuthRepository.normalizeServerUrl(typedAddress).toString() }.getOrNull()
            ?: return null
        return servers.firstOrNull { it.id == id }
    }

    /**
     * A webui server, not a Hermes dashboard. A record saved before the kind existed (null)
     * was a webui server (iOS `ServerAccount.kind` decodes as `.webui`).
     */
    fun isWebui(account: ServerAccount): Boolean = account.kind != ServerKind.Dashboard

    /** Whether [saved] at the address shows the Replace… offer (iOS `offersWebuiReplace`). */
    fun offersReplace(saved: ServerAccount?): Boolean = saved != null && isWebui(saved)

    /** Whether a confirmed Replace may swap [saved] for the dashboard. */
    fun canReplace(saved: ServerAccount?, replacing: Boolean): Boolean =
        replacing && saved != null && isWebui(saved)
}
