package com.uzairansar.hermex.data.settings

import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.HermesApiClient
import kotlinx.serialization.json.put

/**
 * The guided fix that makes one gateway serve every Profile (iOS `HermesGatewayMigrationClient`,
 * `HermesProfileServing.swift:138-172`): read the preflight, remove a duplicate bot credential
 * from the Profile that shouldn't keep it, then start the migration, which restarts the gateway.
 */
class HermesGatewayMigrationClient(
    private val api: HermesApiClient,
    private val rpc: HermesHostRpc,
) : GatewayMigrationClient {

    override suspend fun plan(): HermesMigrationPlan = try {
        HermesMigrationPlan(api.gatewayMigrationPlan())
    } catch (error: Throwable) {
        throw settingsFailure(error)
    }

    /**
     * Removes [bot]'s credential from [profile]'s `.env`. A key the `.env` lacks (404) is left for
     * the plan read that follows to judge; the host never sends a value back.
     */
    override suspend fun remove(bot: HermesDuplicateBot, profile: String) {
        for (key in bot.keys) {
            try {
                api.removeHermesEnvironment(key, profile)
            } catch (refused: ApiError.Http) {
                if (refused.statusCode == 404) continue
                throw settingsFailure(refused)
            } catch (error: Throwable) {
                throw settingsFailure(error)
            }
        }
    }

    /** Starts the migration. Its answer means only that it started; the gateway then restarts. */
    override suspend fun migrate() {
        try {
            api.migrateGateway()
        } catch (error: Throwable) {
            throw settingsFailure(error)
        }
    }

    /**
     * Whether [profile]'s chats open on this Webapp, joining its socket for a moment. The probe is
     * a `profiles.describe` on the host socket, which a Webapp refuses for a Profile it doesn't
     * serve. From Settings the model passes no Profile, so this read is the chat screen's path.
     */
    override suspend fun opens(profile: String): Boolean = try {
        rpc.call(
            com.uzairansar.hermex.transport.HermesMethod.ProfilesDescribe,
            kotlinx.serialization.json.buildJsonObject { put("name", profile) },
            timeoutMillis = 10_000L,
        )
        true
    } catch (_: Throwable) {
        false
    }
}
