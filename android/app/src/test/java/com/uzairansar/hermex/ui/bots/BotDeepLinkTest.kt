package com.uzairansar.hermex.ui.bots

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The bot deep link and its router, ported from iOS `BotDeepLinkTests`: what
 * `hermes-agent://bot?...` encodes, and what the router does before any navigation — Bot Mode
 * off, signed out, a link for another server, a removed server or connection, an unknown Profile.
 */
class BotDeepLinkTest {
    private val serverA = "https://a.example"
    private val serverB = "https://b.example"
    private val connectionID = UUID.randomUUID().toString()

    private fun destination(
        server: String = serverA,
        connectionID: String = this.connectionID,
        profile: String = "inbox-triage",
        conversation: String? = null,
        opensScreen: Boolean = false,
    ) = BotDestination(server, connectionID, profile, conversation, opensScreen)

    private fun account(url: String, isHermes: Boolean = false) =
        BotDeepLinkAccount(id = url, urlString = url, isHermesServer = isHermes)

    private fun resolve(
        destination: BotDestination,
        accounts: List<BotDeepLinkAccount> = listOf(account(serverA)),
        activeServer: String? = serverA,
        isLoggedIn: Boolean = true,
        isBotModeEnabled: Boolean = true,
        connectionId: String? = connectionID,
    ) = BotDeepLinkRouter.resolve(
        destination,
        accounts,
        activeServer,
        isLoggedIn,
        isBotModeEnabled,
        savedConnectionId = { connectionId },
    )

    @Test
    fun `a link round-trips the identity it routes by, including unicode and a screen`() {
        for (profile in listOf("inbox-triage", "Chef de Cuisine", "日報")) {
            val sent = destination(profile = profile, conversation = "root-7")
            val raw = BotDeepLink.url(sent)
            assertTrue(raw!!.startsWith("hermes-agent://bot?"))
            assertEquals(sent, BotDeepLink.destination(raw))
        }

        val plain = destination()
        assertEquals(plain, BotDeepLink.destination(BotDeepLink.url(plain)!!))
        val screen = destination(opensScreen = true)
        assertEquals(true, BotDeepLink.destination(BotDeepLink.url(screen)!!)?.opensScreen)
    }

    @Test
    fun `a link that cannot name one bot without guessing is dropped`() {
        val complete = "hermes-agent://bot?server=https://a.example&connection=$connectionID&profile=inbox-triage"
        assertEquals(destination(), BotDeepLink.destination(complete))

        for (raw in listOf(
            "hermes-agent://bot?connection=$connectionID&profile=inbox-triage",
            "hermes-agent://bot?server=https://a.example&profile=inbox-triage",
            "hermes-agent://bot?server=https://a.example&connection=not-a-uuid&profile=inbox-triage",
            "hermes-agent://bot?server=https://a.example&connection=$connectionID&profile=%20",
            "hermes-agent://bot?server=%20&connection=$connectionID&profile=inbox-triage",
            "hermes-agent://session?id=$connectionID",
            "https://a.example/bot?server=https://a.example&connection=$connectionID&profile=inbox-triage",
            null,
        )) {
            assertNull("dropped: $raw", BotDeepLink.destination(raw))
        }

        // A trailing slash still matches the registry's normalized server address.
        val trailing = "hermes-agent://bot?server=https://a.example/&connection=$connectionID&profile=inbox-triage"
        assertEquals(destination(server = "https://a.example"), BotDeepLink.destination(trailing))
    }

    @Test
    fun `the route value round-trips through the sessions argument`() {
        val destination = destination(profile = "Chef de Cuisine", conversation = "root 7", opensScreen = true)
        val value = BotDeepLink.routeValue(destination)
        assertEquals(destination, BotDeepLink.parseRouteValue(value))
        assertNull(BotDeepLink.parseRouteValue("not|enough"))
        assertNull(BotDeepLink.parseRouteValue(null))
    }

    @Test
    fun `a removed server or replaced connection opens the app normally`() {
        val otherConnection = UUID.randomUUID().toString()
        assertEquals(
            BotDeepLinkOutcome.Ignore,
            resolve(destination(), accounts = listOf(account(serverB)), activeServer = serverB),
        )
        assertEquals(BotDeepLinkOutcome.Ignore, resolve(destination(), connectionId = null))
        assertEquals(BotDeepLinkOutcome.Ignore, resolve(destination(), connectionId = otherConnection))
    }

    @Test
    fun `a link for the active server opens and one for another server switches first`() {
        assertEquals(
            BotDeepLinkOutcome.Open(destination()),
            resolve(destination(), accounts = listOf(account(serverA), account(serverB)), activeServer = serverA),
        )
        assertEquals(
            BotDeepLinkOutcome.SwitchServer(serverB, destination(server = serverB)),
            resolve(
                destination(server = serverB),
                accounts = listOf(account(serverA), account(serverB)),
                activeServer = serverA,
            ),
        )
    }

    @Test
    fun `signed-out links wait for sign-in and webui links need Bot Mode`() {
        assertEquals(
            BotDeepLinkOutcome.WaitForSignIn(destination()),
            resolve(destination(), isLoggedIn = false),
        )
        assertEquals(
            BotDeepLinkOutcome.Ignore,
            resolve(destination(), isBotModeEnabled = false),
        )
        assertEquals(
            BotDeepLinkOutcome.Open(destination()),
            resolve(destination(), accounts = listOf(account(serverA, isHermes = true)), isBotModeEnabled = false),
        )
    }

    @Test
    fun `an inbox link waits while connecting and settles when no connection exists`() {
        assertTrue(BotDeepLinkRouter.inboxCanAnswer(BotInboxLink.Live, hasConnection = true, hasSettled = true))
        assertFalse(BotDeepLinkRouter.inboxCanAnswer(BotInboxLink.Connecting, hasConnection = true, hasSettled = true))
        assertFalse(BotDeepLinkRouter.inboxCanAnswer(BotInboxLink.Disconnected, hasConnection = true, hasSettled = true))
        assertTrue(BotDeepLinkRouter.inboxCanAnswer(BotInboxLink.Idle, hasConnection = false, hasSettled = true))
        assertFalse(BotDeepLinkRouter.inboxCanAnswer(BotInboxLink.Idle, hasConnection = false, hasSettled = false))
    }

    @Test
    fun `roster resolution matches only the named connection and profile`() {
        val profiles = listOf(
            BotSummary(id = "inbox-triage", name = "Inbox Triage", description = null, model = null, isActive = false, isDefault = false),
            BotSummary(id = "default", name = "Hermes", description = null, model = null, isActive = false, isDefault = true),
        )
        assertEquals("inbox-triage", BotDeepLinkRouter.profile(destination(), connectionID, profiles)?.id)
        assertNull(BotDeepLinkRouter.profile(destination(), UUID.randomUUID().toString(), profiles))
        assertNull(BotDeepLinkRouter.profile(destination(), null, profiles))
        assertNull(BotDeepLinkRouter.profile(destination(profile = "retired"), connectionID, profiles))
    }
}
