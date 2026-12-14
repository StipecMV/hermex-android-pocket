package com.uzairansar.hermex.network

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * #435: the app trusts the CAs the user installed, so a self-hosted dashboard behind a private CA
 * (Caddy's Local Authority for dashboard.richtar.bratislava) connects the way it does on iOS after
 * the user enables full trust for that root. Android ignores user-installed CAs for an app that
 * does not name them in a network security config.
 *
 * The unit test reads the module's own sources, the way `ComposeLocalizedStringCatalogTest` does;
 * `PrivateCaTrustTest` (androidTest) parses the packaged resource on a device.
 */
class PrivateCaTrustConfigTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()
    private val config = File("src/main/res/xml/network_security_config.xml").readText()

    @Test
    fun theApplicationPointsAtTheNetworkSecurityConfig() {
        assertTrue(
            "the manifest must name the config, or Android never reads it",
            manifest.contains("android:networkSecurityConfig=\"@xml/network_security_config\""),
        )
    }

    @Test
    fun theConfigTrustsSystemAndUserCertificates() {
        assertTrue(config.contains("<certificates src=\"system\" />"))
        assertTrue("user-installed CAs must be trusted", config.contains("<certificates src=\"user\" />"))
    }

    @Test
    fun cleartextStaysAllowedAsTheManifestHadIt() {
        // A network security config overrides `usesCleartextTraffic` on API 24+; the app's own
        // `requireAllowedServerTransport` keeps plain HTTP to private-network and Tailscale hosts.
        assertTrue(manifest.contains("android:usesCleartextTraffic=\"true\""))
        assertTrue(config.contains("cleartextTrafficPermitted=\"true\""))
    }
}
