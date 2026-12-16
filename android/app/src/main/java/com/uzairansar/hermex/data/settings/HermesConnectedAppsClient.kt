package com.uzairansar.hermex.data.settings

import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.transport.HermesMethod
import java.net.URI
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What starting a sign-in came to (iOS `HermesConnectedAppsClient.SignIn`). */
sealed interface ConnectedAppsSignIn {
    /** Open [url] in the browser, then tell the host with `finished(profile, opId)`. */
    data class Link(val url: String, val opId: String) : ConnectedAppsSignIn
    /** The app was already connected; there is nothing to open. */
    data object Connected : ConnectedAppsSignIn
}

/**
 * The Connected Apps screen's client on a Hermes host (iOS `HermesConnectedAppsClient`,
 * `HermesConnectedAppsClient.swift:97-196`): the `connectors.*` RPCs for one Profile's own Nous
 * account, over the sign-in and socket the server's other screens share. Every call names the
 * Profile and nothing is cached. A refusal that means the host has nothing to show throws
 * [HermesConnectedAppsDeadEnd].
 */
interface ConnectedAppsClient {
    /** The host's Profiles and the one to start on, its default. */
    suspend fun profiles(): HermesProfiles
    /** Every app [profile] can connect, in the host's catalog order, each with its accounts. */
    suspend fun apps(profile: String): List<HermesConnectedApp>
    /**
     * Starts [appId]'s sign-in, or repairs [repairing]'s account. The host hands back a sign-in
     * that is still open rather than a new one, even after its pending account was removed, and
     * that link is dead (the portal answers 404). So a link whose account the host no longer lists
     * is closed and asked for once more, which mints a fresh one.
     */
    suspend fun signIn(profile: String, appId: String, repairing: HermesConnectedApp.Account?): ConnectedAppsSignIn
    /** Tells the host the browser came back, so it reads the account now. */
    suspend fun finished(profile: String, opId: String)
    /** Removes one account from [profile]: a connected one disconnects, a pending one cancels. */
    suspend fun remove(account: HermesConnectedApp.Account, profile: String)
}

class HermesConnectedAppsClient(
    private val api: HermesApiClient,
    private val rpc: HermesHostRpc,
) : ConnectedAppsClient {

    private val environment = HermesEnvironmentClient(api)

    override suspend fun profiles(): HermesProfiles = environment.profiles()

    override suspend fun apps(profile: String): List<HermesConnectedApp> = gateway {
        val catalog = rpc.call(
            HermesMethod.ConnectorsCatalog,
            buildJsonObject { put("profile", profile) },
        )
        val list = rpc.call(
            HermesMethod.ConnectorsList,
            buildJsonObject {
                put("profile", profile)
                put("owner", ACCOUNT_OWNER)
            },
        )
        val accounts = rpc.call(
            HermesMethod.ConnectorsAccounts,
            buildJsonObject { put("profile", profile) },
        )
        if (list.flag("available") == false) throw HermesConnectedAppsDeadEnd.Unavailable
        HermesConnectedApp.apps(catalog = catalog, list = list, accounts = accounts)
    }

    override suspend fun signIn(
        profile: String,
        appId: String,
        repairing: HermesConnectedApp.Account?,
    ): ConnectedAppsSignIn = gateway {
        val start = buildJsonObject {
            put("profile", profile)
            put("owner", ACCOUNT_OWNER)
            put("connectors", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(appId))))
            put("reconnect", repairing != null)
            if (repairing?.alias != null) put("alias", repairing.alias)
            else if (repairing != null) put("connection_id", repairing.id)
        }
        var opened = opened(rpc.call(HermesMethod.ConnectorsConnect, start))
        val account = opened.accountId
        val firstOpId = opened.opId
        if (account != null && firstOpId != null) {
            val listed = rpc.call(
                HermesMethod.ConnectorsAccounts,
                buildJsonObject { put("profile", profile) },
            ).list("accounts") ?: emptyList()
            val stillListed = listed.any { (it as? JsonObject)?.text("connection_id") == account }
            if (!stillListed) {
                rpc.call(
                    HermesMethod.ConnectionRespond,
                    buildJsonObject {
                        put("profile", profile)
                        put("owner", ACCOUNT_OWNER)
                        put("op_id", firstOpId)
                        put(
                            "result",
                            buildJsonObject { put("settled_by", "continue") },
                        )
                    },
                )
                opened = opened(rpc.call(HermesMethod.ConnectorsConnect, start))
            }
        }
        val link = opened.link
        val opId = opened.opId
        if (link == null || opId == null) ConnectedAppsSignIn.Connected else ConnectedAppsSignIn.Link(link, opId)
    }

    override suspend fun finished(profile: String, opId: String) {
        try {
            gateway {
                rpc.call(
                    HermesMethod.ConnectorsOperationWake,
                    buildJsonObject {
                        put("profile", profile)
                        put("owner", ACCOUNT_OWNER)
                        put("op_id", opId)
                    },
                )
            }
        } catch (_: Throwable) {
            // A sign-in that already settled has no operation left to wake, and that refusal is
            // not an error (iOS `finished` uses `try?`).
        }
    }

    override suspend fun remove(account: HermesConnectedApp.Account, profile: String) {
        gateway {
            rpc.call(
                HermesMethod.ConnectorsAccountsRemove,
                buildJsonObject {
                    put("profile", profile)
                    put("connection_id", account.id)
                },
            )
        }
    }

    private data class Opened(val link: String?, val opId: String?, val accountId: String?)

    /**
     * One `connectors.connect` answer: the link to open, and the operation and account behind it.
     * A connected app has no link; a link that is not HTTPS never opens.
     */
    private fun opened(reply: JsonObject): Opened {
        val target = (reply.list("targets")?.firstOrNull() as? JsonObject) ?: EMPTY_JSON_OBJECT
        val text = target.text("connect_url")
        if (text.isNullOrEmpty()) {
            if (target.text("state") == "connected" || reply.flag("settled") == true) {
                return Opened(null, null, null)
            }
            throw SettingsRefusal("The host did not return a sign-in link.")
        }
        val uri = runCatching { URI(text) }.getOrNull()
        val opId = reply.text("op_id")
        if (uri == null || uri.scheme?.lowercase() != "https" || opId.isNullOrEmpty()) {
            throw SettingsRefusal("The host's sign-in link is unusable.")
        }
        return Opened(text, opId, target.text("connection_id"))
    }

    private suspend fun <T> gateway(work: suspend () -> T): T = try {
        work()
    } catch (error: Throwable) {
        throw HermesConnectedAppsDeadEnd.from(error) ?: error
    }

    private companion object {
        val ACCOUNT_OWNER: JsonObject = buildJsonObject { put("type", "account") }
    }
}
