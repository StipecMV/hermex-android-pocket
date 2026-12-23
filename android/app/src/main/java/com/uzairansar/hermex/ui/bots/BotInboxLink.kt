package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.network.ApiError
import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The Bots inbox's link state (iOS `BotInbox.Link`, `BotInbox.swift:6`, and the advice/retry
 * rules in `BotConnectionAdvice`, `BotProtocol.swift:94-141`).
 *
 * Android's roster reads the host over REST rather than holding the inbox socket iOS owns, so the
 * same link states ride the roster read: [BotInboxLink.Connecting] while a read is in flight,
 * [BotInboxLink.Live] once it lands, and [BotInboxLink.Disconnected] when a retryable failure
 * leaves stale rows on screen. The failure rules are kept pure so the ViewModel and the screen
 * make the same decision, and the tests can pin them against iOS.
 */
enum class BotInboxLink { Idle, Connecting, Live, Disconnected }

/** The button the inbox banner offers for its current state (iOS `BotsInboxView.swift:160-179`). */
enum class BotInboxLinkAction { SignIn, Address, Reconnect }

/** A link failure in the terms iOS's `BotFailure`/`URLError` advice reads. */
sealed interface BotInboxFailure {
    data class Http(val statusCode: Int) : BotInboxFailure

    data class Transport(val reason: String? = null) : BotInboxFailure

    data class Other(val message: String? = null) : BotInboxFailure
}

/** What the inbox draws for its link. [link] is the state, the rest are the banner facts. */
data class BotInboxLinkState(
    val link: BotInboxLink = BotInboxLink.Idle,
    val errorMessage: String? = null,
    val routeAdvice: String? = null,
    val needsSignIn: Boolean = false,
    val needsAddress: Boolean = false,
    val isReconnecting: Boolean = false,
) {
    /** The message the banner draws, error first like iOS `inbox.errorMessage ?? inbox.routeAdvice`. */
    val bannerMessage: String? get() = errorMessage ?: routeAdvice

    /** The banner's action, or null when no banner is drawn. */
    val action: BotInboxLinkAction?
        get() = when {
            bannerMessage == null -> null
            needsSignIn -> BotInboxLinkAction.SignIn
            needsAddress -> BotInboxLinkAction.Address
            else -> BotInboxLinkAction.Reconnect
        }

    val showsReconnecting: Boolean get() = isReconnecting && bannerMessage == null && link != BotInboxLink.Live

    /** True while the roster has not settled for the first time (iOS `isLoadingRoster`). */
    val isLoadingRoster: Boolean
        get() = link != BotInboxLink.Live && errorMessage == null && routeAdvice == null
}

/** One failure update: the next state and the route-failure counter the caller keeps. */
data class BotInboxLinkUpdate(val state: BotInboxLinkState, val routeFailures: Int)

object BotInboxLinkPolicy {
    /** Consecutive route failures before the inbox switches from reconnecting to advice. */
    const val ROUTE_FAILURES_BEFORE_ADVICE = 3

    fun failureOf(error: Throwable): BotInboxFailure = when (error) {
        is ApiError.Unauthorized -> BotInboxFailure.Http(401)
        is ApiError.Http -> BotInboxFailure.Http(error.statusCode)
        is ApiError.Network -> BotInboxFailure.Transport(error.message)
        is IOException -> BotInboxFailure.Transport(error.message)
        else -> BotInboxFailure.Other(error.message)
    }

    /** iOS `BotConnectionAdvice.isRetryable`: whether a failure earns another connect attempt. */
    fun isRetryable(failure: BotInboxFailure): Boolean = when (failure) {
        is BotInboxFailure.Http -> when (failure.statusCode) {
            -32601, 4001, 4090, 4130 -> false
            408, 429 -> true
            in 400 until 500 -> false
            else -> true
        }
        is BotInboxFailure.Transport -> true
        is BotInboxFailure.Other -> true
    }

    /** iOS `BotInbox.isRouteFailure`: network loss, a proxy's 5xx or Cloudflare's 52x. */
    fun isRouteFailure(failure: BotInboxFailure): Boolean = when (failure) {
        is BotInboxFailure.Http -> failure.statusCode in 502..504 || failure.statusCode in 520..530
        is BotInboxFailure.Transport -> true
        is BotInboxFailure.Other -> false
    }

    fun needsSignIn(failure: BotInboxFailure): Boolean =
        failure is BotInboxFailure.Http && failure.statusCode == 401

    fun needsAddress(failure: BotInboxFailure): Boolean = false

    /** iOS `BotConnectionAdvice.message(for:address:)`, mapped onto Android's REST errors. */
    fun message(failure: BotInboxFailure, address: String): String {
        val host = address.toHttpUrlOrNull()?.host ?: address
        return when {
            failure is BotInboxFailure.Http && failure.statusCode == 400 ->
                "Hermes doesn't accept $host as its address. On the host, set dashboard.public_url to $address, then restart the dashboard."
            failure is BotInboxFailure.Http && failure.statusCode == 401 ->
                "Hermes didn't accept the username or password."
            failure is BotInboxFailure.Http && failure.statusCode == 403 ->
                "Something in front of Hermes, such as Cloudflare Access, blocked the request."
            failure is BotInboxFailure.Http && failure.statusCode == 429 ->
                "Too many sign-in attempts. Wait a minute, then try again."
            failure is BotInboxFailure.Http && failure.statusCode in 502..504 ->
                "Your proxy answered, but Hermes didn't. Check that the dashboard is running on the host."
            failure is BotInboxFailure.Http && failure.statusCode in 520..530 ->
                "Cloudflare can't reach your tunnel. Check that cloudflared and the dashboard are running on the host."
            failure is BotInboxFailure.Other && !failure.message.isNullOrBlank() -> failure.message.orEmpty()
            else -> "Couldn't reach $host. Check the address and network."
        }
    }

    /** A new roster read begins: iOS `open()` sets the link connecting and drops the old error. */
    fun afterStart(current: BotInboxLinkState): BotInboxLinkState =
        current.copy(link = BotInboxLink.Connecting, errorMessage = null, isReconnecting = false)

    /** A roster read landed: the link is live and every advice/failure mark clears. */
    fun afterSuccess(): BotInboxLinkState = BotInboxLinkState(link = BotInboxLink.Live)

    /**
     * A roster read failed (iOS `drop`): a non-retryable failure pins the error and its fix; a
     * retryable one reconnects over any stale rows, and only a run of route failures with no
     * rows turns into route advice.
     */
    fun afterFailure(
        current: BotInboxLinkState,
        failure: BotInboxFailure,
        hasRows: Boolean,
        address: String,
        routeFailures: Int,
    ): BotInboxLinkUpdate {
        if (!isRetryable(failure)) {
            return BotInboxLinkUpdate(
                state = BotInboxLinkState(
                    link = BotInboxLink.Disconnected,
                    errorMessage = message(failure, address),
                    routeAdvice = null,
                    needsSignIn = needsSignIn(failure),
                    needsAddress = needsAddress(failure),
                    isReconnecting = false,
                ),
                routeFailures = 0,
            )
        }
        val route = isRouteFailure(failure)
        val failures = if (route) routeFailures + 1 else 0
        var advice = if (route) current.routeAdvice else null
        if (failures >= ROUTE_FAILURES_BEFORE_ADVICE && !hasRows) {
            advice = message(failure, address)
        }
        return BotInboxLinkUpdate(
            state = BotInboxLinkState(
                link = BotInboxLink.Disconnected,
                errorMessage = null,
                routeAdvice = advice,
                needsSignIn = false,
                needsAddress = false,
                isReconnecting = hasRows,
            ),
            routeFailures = failures,
        )
    }
}
