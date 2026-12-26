package com.uzairansar.hermex.ui

import com.uzairansar.hermex.data.secure.ServerAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #655: a tapped chat notification's `serverId` carries the in-app card's `serverId`
 * (`HttpUrl.toString()` of the signed-in server) or a relay pairing's stored key — not the
 * account id verbatim — so the tap handler resolves it as an address and opens the route on
 * the signed-in account instead of navigating to `sessions` (the reported "opens the
 * dashboard").
 */
class LinkServerTest {

    @Test
    fun theAccountIdFormOpensOnTheSignedInAccount() {
        val account = account(id = "https://desktop.example/", url = "https://desktop.example/")

        assertEquals(
            LinkServerOutcome.Open,
            linkServerOutcome("https://desktop.example/", account.id, listOf(account)),
        )
    }

    @Test
    fun aPathHostsUrlWithItsTrailingSlashResolvesToTheTrimmedAccountId() {
        // ServerRegistry.normalizedId trims the trailing slash on a path host; HttpUrl.toString()
        // (HermexApp's activeServerKey, the cards' serverId) keeps it.
        val account = account(id = "https://example.test/hermes", url = "https://example.test/hermes/")

        assertEquals(
            LinkServerOutcome.Open,
            linkServerOutcome("https://example.test/hermes/", account.id, listOf(account)),
        )
    }

    @Test
    fun theCanonicalNoSlashFormMatchesTheRootAccount() {
        val account = account(id = "https://desktop.example/", url = "https://desktop.example/")

        assertEquals(
            LinkServerOutcome.Open,
            linkServerOutcome("https://desktop.example", account.id, listOf(account)),
        )
    }

    @Test
    fun aBareHostInTheLinkResolvesToTheAccount() {
        val account = account(id = "https://desktop.example/", url = "https://desktop.example/")

        assertSame(account, LinkServerResolver.resolve("desktop.example", listOf(account)))
    }

    @Test
    fun aPairingKeyNamingAnotherSavedAccountSwitchesToIt() {
        val active = account(id = "https://desktop.example/", url = "https://desktop.example/")
        val other = account(id = "https://other.example/", url = "https://other.example/")

        assertEquals(
            LinkServerOutcome.SwitchTo(other.id),
            linkServerOutcome("https://other.example/", active.id, listOf(active, other)),
        )
    }

    @Test
    fun aStalePairingKeyOpensTheRouteOnTheSignedInAccountInsteadOfSessions() {
        // The relay push's serverId is the pairing's stored key; after a host move that may be
        // an address no saved account has. The chat link still asks for its session, so it opens
        // on the signed-in account — the old `navigateSingleTop("sessions")` fallback is the bug.
        val active = account(id = "https://desktop.example/", url = "https://desktop.example/")

        assertEquals(
            LinkServerOutcome.Open,
            linkServerOutcome("https://old-host.example:3000/", active.id, listOf(active)),
        )
        assertNull(LinkServerResolver.resolve("https://old-host.example:3000/", listOf(active)))
    }

    @Test
    fun aLinkWithoutAServerOpensOnTheSignedInAccount() {
        val active = account(id = "https://desktop.example/", url = "https://desktop.example/")

        assertEquals(LinkServerOutcome.Open, linkServerOutcome(null, active.id, listOf(active)))
        assertEquals(LinkServerOutcome.Open, linkServerOutcome("   ", active.id, listOf(active)))
    }

    @Test
    fun withoutASignedInAccountAnyLinkOpens() {
        val other = account(id = "https://other.example/", url = "https://other.example/")

        assertEquals(LinkServerOutcome.Open, linkServerOutcome("https://other.example/", null, listOf(other)))
    }

    @Test
    fun anAccountStoredUnderTheOldRootIdStillMatchesItsPathAddress() {
        // An id saved before #497 forced the root URL even for a path host; the account's
        // urlString is the path one the notification carries.
        val account = account(id = "https://example.test/", url = "https://example.test/hermes/")

        assertSame(account, LinkServerResolver.resolve("https://example.test/hermes/", listOf(account)))
        assertTrue(linkServerOutcome("https://example.test/hermes/", account.id, listOf(account)) is LinkServerOutcome.Open)
    }

    private fun account(id: String, url: String): ServerAccount = ServerAccount(
        id = id,
        urlString = url,
        displayName = "Desktop",
        initials = "DE",
    )
}
