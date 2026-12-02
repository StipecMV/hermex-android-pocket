package com.uzairansar.hermex.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * `SignInMethods.offeredBy` against the six shapes iOS's `HermesSignInMethod.offered(by:)`
 * answers (`BotProtocol.swift:515-525`): the flag decides whether the host is a dashboard at
 * all, then `auth_providers`/`auth_flows` pick the methods, with a password as the fallback.
 */
class SignInMethodsTest {
    @Test
    fun absentAuthRequiredIsNotADashboard() {
        assertNull(SignInMethods.offeredBy(HostStatusResponse(version = "0.23.5")))
    }

    @Test
    fun aHostWithoutSignInOffersTheOpenMethodAlone() {
        assertEquals(
            listOf(SignInMethod.Open),
            SignInMethods.offeredBy(
                HostStatusResponse(
                    authRequired = false,
                    authProviders = listOf("basic"),
                    authFlows = listOf("native_pkce"),
                ),
            ),
        )
    }

    @Test
    fun basicProviderAndPkceFlowOfferPasswordThenBrowser() {
        assertEquals(
            listOf(SignInMethod.Password, SignInMethod.Browser),
            SignInMethods.offeredBy(
                HostStatusResponse(
                    authRequired = true,
                    authProviders = listOf("basic", "conduit-local-live"),
                    authFlows = listOf("cookie", "native_pkce"),
                ),
            ),
        )
    }

    @Test
    fun basicProviderAloneOffersAPassword() {
        assertEquals(
            listOf(SignInMethod.Password),
            SignInMethods.offeredBy(
                HostStatusResponse(authRequired = true, authProviders = listOf("basic")),
            ),
        )
    }

    @Test
    fun pkceFlowAloneOffersOnlyTheBrowser() {
        assertEquals(
            listOf(SignInMethod.Browser),
            SignInMethods.offeredBy(
                HostStatusResponse(authRequired = true, authFlows = listOf("native_pkce")),
            ),
        )
    }

    @Test
    fun aDashboardListingNeitherStillOffersAPassword() {
        assertEquals(
            listOf(SignInMethod.Password),
            SignInMethods.offeredBy(
                HostStatusResponse(authRequired = true, authProviders = emptyList(), authFlows = emptyList()),
            ),
        )
        assertEquals(
            listOf(SignInMethod.Password),
            SignInMethods.offeredBy(HostStatusResponse(authRequired = true)),
        )
    }
}
