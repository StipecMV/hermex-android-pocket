package com.uzairansar.hermex.ui.onboarding

import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.data.repository.AuthRepository
import com.uzairansar.hermex.data.secure.ServerAccount

/**
 * Onboarding has no server switcher, so the address of a saved Hermes server switches to
 * it from Connect, with no probe or sign-in (iOS `OnboardingViewModel.opensSavedHermesServer`,
 * #1331): its home opens, or its own sign-in form when it has no saved sign-in. Only a
 * dashboard (iOS `.hermes`) qualifies; a webui at the same address goes through the normal
 * probe and password path.
 */
object OnboardingSavedServerPolicy {
    /** The saved dashboard [typedAddress] names, or null when it names none. */
    fun savedDashboardServer(
        typedAddress: String,
        servers: List<ServerAccount>,
    ): ServerAccount? {
        if (typedAddress.isBlank()) return null
        val id = runCatching { AuthRepository.normalizeServerUrl(typedAddress).toString() }.getOrNull()
            ?: return null
        return servers.firstOrNull { it.id == id && it.kind == ServerKind.Dashboard }
    }
}
