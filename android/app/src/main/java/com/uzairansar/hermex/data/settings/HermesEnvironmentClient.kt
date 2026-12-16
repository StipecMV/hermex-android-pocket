package com.uzairansar.hermex.data.settings

import com.uzairansar.hermex.core.network.HermesApiClient

/** The host's Profiles and the one a settings page starts on. */
data class HermesProfiles(val names: List<String>, val initial: String)

/**
 * The API Keys screen's client on a Hermes host (iOS `HermesEnvironmentClient`,
 * `HermesEnvironmentClient.swift:100-160`): one Profile's `.env` under `/api/env`, over the
 * sign-in and headers the server's screens share. Every request names the Profile, and nothing is
 * cached, so a key never shows under another server or Profile. A value goes out once in a
 * write's body and is never read back.
 */
interface EnvironmentClient {
    /** The host's Profiles, and the one to start on: the default, else the first listed. */
    suspend fun profiles(): HermesProfiles
    /** Every key the host knows for [profile], set or not. */
    suspend fun keys(profile: String): List<HermesEnvKey>
    suspend fun set(name: String, value: String, profile: String)
    suspend fun remove(name: String, profile: String)
}

class HermesEnvironmentClient(private val api: HermesApiClient) : EnvironmentClient {

    /**
     * The host's Profiles over `GET /api/profiles`, the companion of iOS's
     * `HermesCronClient.cronProfiles` (`profiles.list` with `include_sessions: false`). Its rows
     * carry the same `name` and `is_default` the screens read.
     */
    override suspend fun profiles(): HermesProfiles {
        val response = try {
            api.profiles()
        } catch (error: Throwable) {
            throw settingsFailure(error)
        }
        val names = response.profiles.orEmpty().mapNotNull { it.name }
        val initial = response.profiles.orEmpty().firstOrNull { it.isDefault == true }?.name
            ?: names.firstOrNull()
            ?: "default"
        return HermesProfiles(names = names, initial = initial)
    }

    override suspend fun keys(profile: String): List<HermesEnvKey> = try {
        HermesEnvKey.parse(api.hermesEnvironment(profile))
    } catch (error: Throwable) {
        throw settingsFailure(error)
    }

    override suspend fun set(name: String, value: String, profile: String) {
        try {
            api.setHermesEnvironment(name, value, profile)
        } catch (error: Throwable) {
            throw settingsFailure(error)
        }
    }

    override suspend fun remove(name: String, profile: String) {
        try {
            api.removeHermesEnvironment(name, profile)
        } catch (error: Throwable) {
            throw settingsFailure(error)
        }
    }
}
