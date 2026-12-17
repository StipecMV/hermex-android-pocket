package com.uzairansar.hermex.push

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HermexPluginUpdateTest {
    @Test
    fun releaseManifestVersionParsesFromPluginYaml() {
        val manifest = "# comment\nname: hermex-push\nversion: \"0.8.3\"\n"
        assertEquals("0.8.3", HermexPushPlugin.releasedVersion(manifest)?.text)
        assertNull(HermexPushPlugin.releasedVersion("name: hermex-push\n"))
    }

    @Test
    fun hostListingReadsInstalledAndUpdateTarget() {
        val body = buildJsonObject {
            putJsonArray("plugins") {
                add(buildJsonObject {
                    put("key", "hermex-push")
                    put("version", "0.8.1")
                    put("update_available", true)
                    put("update_target", "0.8.2")
                })
            }
        }
        val listing = HermexPushPlugin.hostListing(body)
        assertEquals("0.8.1", listing?.installed?.text)
        assertEquals("0.8.2", listing?.updateTarget)
        assertNull(HermexPushPlugin.hostListing(body, named = "hermex-screen"))
    }

    @Test
    fun latestReleaseCachesForAnHourAndKeepsLastGoodOnFailure() = runTest {
        var now = 0L
        var calls = 0
        var answer: String? = "version: 0.8.2\n"
        val release = HermexLatestRelease(
            url = "https://example.test/plugin.yaml",
            parse = HermexPushPlugin::releasedVersion,
            download = {
                calls += 1
                answer
            },
            nowMillis = { now },
        )
        assertEquals("0.8.2", release.latest()?.text)
        assertEquals(1, calls)
        now = 60_000
        assertEquals("0.8.2", release.latest()?.text)
        assertEquals(1, calls)

        now = HermexLatestRelease.HOUR_MILLIS + 1
        answer = null
        assertEquals("0.8.2", release.latest()?.text)
        assertEquals(2, calls)

        answer = "version: 0.8.3\n"
        assertEquals("0.8.3", release.latest()?.text)
        assertEquals(3, calls)
    }

    @Test
    fun offersRespectDismissalPerServerAndNewOfferBringsCardBack() {
        val offers = HermexPushUpdateOffers(MemoryUpdateOfferStore(), nowMillis = { 0L })
        val loaded = PushPluginVersion.parse("0.7.3")!!
        offers.record(HermexPushPluginUpdate.Available(loaded), "server-a")
        val offer = offers.cardOffer("server-a")!!
        offers.dismiss(offer, "server-a")
        assertNull(offers.cardOffer("server-a"))
        // A different server is unaffected.
        offers.record(HermexPushPluginUpdate.Available(loaded), "server-b")
        assertEquals(offer, offers.cardOffer("server-b"))
        // A new target is a different offer and comes back on server-a.
        offers.record(HermexPushPluginUpdate.Newer(PushPluginVersion.parse("0.8.2")!!, "0.8.3"), "server-a")
        val newer = offers.cardOffer("server-a")
        assertTrue(newer?.kind is HermexPushUpdateOffer.Kind.Newer)
    }

    @Test
    fun staleReadCannotRestoreAnOffer() {
        val offers = HermexPushUpdateOffers(MemoryUpdateOfferStore(), nowMillis = { 0L })
        val loaded = PushPluginVersion.parse("0.8.1")!!
        val stale = offers.beginRead("server-a")
        offers.record(HermexPushPluginUpdate.Available(loaded), "server-a")
        offers.record(HermexPushPluginUpdate.UpToDate(PushPluginVersion.parse("0.8.2")!!), "server-a")
        offers.record(HermexPushPluginUpdate.Available(loaded), "server-a", readSince = stale)
        assertNull(offers.offer("server-a"))
    }

    @Test
    fun updateControllerChecksHostAndOffersUpdate() = runTest {
        val host = FakeHost(
            loaded = "0.8.1",
            installed = "0.8.1",
        )
        val offers = HermexPushUpdateOffers(MemoryUpdateOfferStore(), nowMillis = { 0L })
        val latest = HermexLatestRelease(
            url = "https://example.test",
            parse = HermexPushPlugin::releasedVersion,
            download = { "version: 0.8.3\n" },
            nowMillis = { 0L },
        )
        val controller = HermesPushUpdateController(
            serverKey = "server-a",
            host = host,
            offers = offers,
            latestRelease = latest,
            isPaired = { true },
        )
        controller.checkIfDue()
        assertTrue(controller.offer.value?.kind is HermexPushUpdateOffer.Kind.Required)
        assertTrue(controller.updatePlugin())
        assertEquals(listOf(false, true), host.enabledCalls)
        assertTrue(host.installedCalls > 0)
    }

    private class FakeHost(
        private val loaded: String,
        private var installed: String,
    ) : PushHostPreparing {
        var enabled = true
        val enabledCalls = mutableListOf<Boolean>()
        var installedCalls = 0
        override suspend fun readPairing(): PushPairingRead = error("unused")
        override suspend fun pluginOnDisk(): Boolean? = true
        override suspend fun setRelayAddress(value: String): Int = 200
        override suspend fun installPlugin(): Int {
            installed = "0.8.3"
            return 200
        }
        override suspend fun setPluginEnabled(enabled: Boolean): Int {
            this.enabled = enabled
            enabledCalls += enabled
            return 200
        }
        override suspend fun restartGateway(): Int = 200
        override suspend fun loadedPluginVersion(): PushPluginVersion = PushPluginVersion.parse(loaded)!!
        override suspend fun installedPluginVersion(): PushPluginVersion {
            installedCalls += 1
            return PushPluginVersion.parse(installed)!!
        }
    }
}
