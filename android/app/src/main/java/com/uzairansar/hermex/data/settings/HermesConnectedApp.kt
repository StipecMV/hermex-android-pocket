package com.uzairansar.hermex.data.settings

import kotlinx.serialization.json.JsonObject

/**
 * One app a Profile can connect through Nous Portal (iOS `HermesConnectedApp`,
 * `HermesConnectedAppsClient.swift:5-75`): the host's catalog row joined with that Profile's
 * accounts for it. `id` is the catalog slug, which every call names the app by.
 */
data class HermesConnectedApp(
    val id: String,
    val name: String,
    /** The catalog's description, nil when it is the catalog's filler ("Use Notion through Hermes"). */
    val summary: String?,
    val category: String,
    val isEnabled: Boolean,
    val accounts: List<Account>,
) {
    /** What the app's row offers. One per app, however many accounts it has. */
    enum class State { NotConnected, Waiting, Connected, NeedsReconnect, TurnedOff }

    /** One account of an app. A retired one, left behind by a reconnect, is never listed. */
    data class Account(
        /** The host's `connection_id`. */
        val id: String,
        /** The host's own label for the account, shown when it has no `alias`. */
        val label: String,
        /** The name the user or the agent gave it, when it has one. */
        val alias: String?,
        val status: String,
    ) {
        val title: String get() = alias ?: label
        val isConnected: Boolean get() = status == "active"
        val isPending: Boolean get() = status == "pending"
    }

    val state: State
        get() = when {
            !isEnabled -> State.TurnedOff
            accounts.any { it.isConnected } -> State.Connected
            accounts.any { it.isPending } -> State.Waiting
            accounts.isEmpty() -> State.NotConnected
            else -> State.NeedsReconnect
        }

    /** The account a Reconnect repairs: the first one that neither works nor is still signing in. */
    val accountToRepair: Account? get() = accounts.firstOrNull { !it.isConnected && !it.isPending }

    companion object {
        /**
         * Joins the host's three answers. An app the catalog lists without a state row is on and
         * has no accounts; an account whose app left the catalog is dropped with it (iOS
         * `HermesConnectedApp.apps(catalog:list:accounts:)`).
         */
        fun apps(catalog: JsonObject, list: JsonObject, accounts: JsonObject): List<HermesConnectedApp> {
            val turnedOff = mutableSetOf<String>()
            (list.list("connectors") ?: emptyList()).forEach { element ->
                val row = element as? JsonObject ?: return@forEach
                if (row.flag("enabled") == false) {
                    row.text("connector")?.let(turnedOff::add)
                }
            }
            val accountsByApp = LinkedHashMap<String, MutableList<Account>>()
            (accounts.list("accounts") ?: emptyList()).forEach { element ->
                val row = element as? JsonObject ?: return@forEach
                if (row.flag("disabled") == true) return@forEach
                val id = row.text("connection_id") ?: return@forEach
                if (id.isEmpty()) return@forEach
                val slug = row.text("connector") ?: return@forEach
                val alias = row.text("alias")?.takeIf { it.isNotEmpty() }
                accountsByApp.getOrPut(slug) { mutableListOf() }.add(
                    Account(
                        id = id,
                        label = row.text("label") ?: slug,
                        alias = alias,
                        status = row.text("status").orEmpty(),
                    ),
                )
            }
            return (catalog.list("connectors") ?: emptyList()).mapNotNull { element ->
                val row = element as? JsonObject ?: return@mapNotNull null
                val slug = row.text("slug")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val name = row.text("name") ?: slug
                val description = row.text("description").orEmpty().trim()
                HermesConnectedApp(
                    id = slug,
                    name = name,
                    summary = description.takeIf { it.isNotEmpty() && it != "Use $name through Hermes" },
                    category = row.text("category").orEmpty(),
                    isEnabled = slug !in turnedOff,
                    accounts = accountsByApp[slug] ?: emptyList(),
                )
            }
        }
    }
}

/** Why a host has no Connected Apps to show, each from its own refusal (iOS `HermesConnectedAppsDeadEnd`). */
sealed class HermesConnectedAppsDeadEnd(val titleKey: String, val explanationKey: String) : Exception() {
    /** -32601: the host has no `connectors.*` methods. */
    data object HostTooOld : HermesConnectedAppsDeadEnd(
        "This Hermes Is Too Old",
        "Connected apps need a newer Hermes release. Update Hermes on your server, then refresh.",
    )

    /** 4031 `CONNECTORS_UNAVAILABLE`: turned off in the host's config, or the Nous account lacks them. */
    data object Unavailable : HermesConnectedAppsDeadEnd(
        "Connected Apps Aren't Available",
        "They are turned off on this server, or this Profile's Nous account doesn't include them.",
    )

    /** 4032 `NEEDS_NOUS_AUTH`: the Profile has no usable Nous sign-in and may not create a guest one. */
    data object NeedsNousSignIn : HermesConnectedAppsDeadEnd(
        "Nous Sign-In Needed",
        "This Profile isn't signed in to Nous Portal. Sign in on the server, then refresh.",
    )

    companion object {
        const val ERROR_CONNECTORS_UNAVAILABLE = 4031
        const val ERROR_NEEDS_NOUS_AUTH = 4032
        const val ERROR_METHOD_NOT_FOUND = -32601

        /** A read's refusal is a host refusal; a connect's or a removal's keeps the host's message. */
        fun from(error: Throwable): HermesConnectedAppsDeadEnd? = when ((error as? HostCallRefusal)?.code) {
            ERROR_METHOD_NOT_FOUND -> HostTooOld
            ERROR_CONNECTORS_UNAVAILABLE -> Unavailable
            ERROR_NEEDS_NOUS_AUTH -> NeedsNousSignIn
            else -> null
        }
    }
}
