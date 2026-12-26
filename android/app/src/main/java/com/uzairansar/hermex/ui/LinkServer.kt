package com.uzairansar.hermex.ui

import com.uzairansar.hermex.data.connection.BotConnectionAddress
import com.uzairansar.hermex.data.secure.ServerAccount

/**
 * Which saved account a link's `serverId` names (#655).
 *
 * Notification links carry the server in several shapes: the in-app cards put
 * `ChatRoute`'s `serverId` there, which is `HttpUrl.toString()` of the signed-in server
 * (`HermexApp` `activeServerKey`), the relay push puts its **pairing key** there
 * (`RelayPushDestination.uri`, the key the pairing was saved under — possibly an address
 * from before a host move), and an external link may spell a bare host. `ServerAccount.id`
 * is none of those verbatim: `ServerRegistry.normalizedId` trims a trailing slash on path
 * hosts. Comparing strings therefore misses ordinary links and the tap handler used to
 * dump the user on the sessions screen; this resolves the requested server as an address.
 */
internal object LinkServerResolver {
    /** The saved account the link names, or null when no saved account is that server. */
    fun resolve(requested: String?, accounts: List<ServerAccount>): ServerAccount? {
        val wanted = requested?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return accounts.firstOrNull { it.id == wanted }
            ?: accounts.firstOrNull { it.urlString == wanted }
            ?: accounts.firstOrNull { account ->
                BotConnectionAddress.sameAddress(wanted, account.urlString) ||
                    BotConnectionAddress.sameAddress(wanted, account.id)
            }
    }
}

/** What a tapped link does with the server it names (#655). */
internal sealed interface LinkServerOutcome {
    /** Open the route on the account that is already signed in. */
    data object Open : LinkServerOutcome

    /** Switch to another saved account first, then open the route there. */
    data class SwitchTo(val accountId: String) : LinkServerOutcome
}

/**
 * The tap handler's decision for a link's `serverId` (#655).
 *
 * A chat link is the user asking for one session: when the server it names cannot be
 * matched to a saved account — a stale pairing key, an old address, a bare host — opening
 * the route on the signed-in account is right, and navigating to `sessions` (the old
 * fallback) is the reported "tap opens the dashboard" bug. Only a link that names a
 * *different saved account* switches servers first.
 */
internal fun linkServerOutcome(
    requestedServerId: String?,
    activeAccountId: String?,
    accounts: List<ServerAccount>,
): LinkServerOutcome {
    if (requestedServerId.isNullOrBlank() || activeAccountId == null) return LinkServerOutcome.Open
    val account = LinkServerResolver.resolve(requestedServerId, accounts) ?: return LinkServerOutcome.Open
    return if (account.id == activeAccountId) LinkServerOutcome.Open else LinkServerOutcome.SwitchTo(account.id)
}
