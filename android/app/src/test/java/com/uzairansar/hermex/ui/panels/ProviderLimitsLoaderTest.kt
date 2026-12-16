package com.uzairansar.hermex.ui.panels

import com.uzairansar.hermex.core.model.ProviderQuotaResponse
import com.uzairansar.hermex.core.model.ProviderSummary
import com.uzairansar.hermex.core.model.ProvidersResponse
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.providerlimits.ProviderLimitsClient
import com.uzairansar.hermex.widget.ProviderLimitsPublisher
import com.uzairansar.hermex.widget.ProviderLimitsSnapshotFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.util.Locale

/**
 * The producer path (#433, iOS `InsightsViewModelTests` limits cases): selection order, failed
 * probes keeping the last card as stale, and the snapshot handed to the widget.
 */
class ProviderLimitsLoaderTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val now = Instant.ofEpochSecond(1_800_000_000)
    private val enUS = Locale.US
    private val server = "https://hermes.example"

    private fun file() = ProviderLimitsSnapshotFile(temp.root)

    private fun <T> notNull(value: T?, message: String = "expected non-null"): T = value ?: throw AssertionError(message)

    private fun quota(json: String): ProviderQuotaResponse =
        HermesJson.decodeFromString(ProviderQuotaResponse.serializer(), json)

    private val openRouter = """
        {"ok":true,"provider":"openrouter","display_name":"OpenRouter","status":"available",
         "quota":{"limit_remaining":4,"usage":6,"limit":10}}
    """.trimIndent()

    private val codex = """
        {"ok":true,"provider":"openai-codex","display_name":"OpenAI Codex","status":"available",
         "account_limits":{"plan":"Plus","available":true,"fetched_at":"2027-01-15T08:00:00Z",
           "windows":[{"label":"5h","remaining_percent":12,"reset_at":"2027-01-15T13:00:00Z"}]}}
    """.trimIndent()

    @Test
    fun `load builds cards in selection order and publishes the widget snapshot`() = runBlocking {
        var reloads = 0
        val publisher = ProviderLimitsPublisher(file()) { reloads += 1 }
        val client = StubLimitsClient(
            providers = ProvidersResponse(
                providers = listOf(
                    ProviderSummary(id = "openai-codex", hasKey = true),
                    ProviderSummary(id = "openrouter", hasKey = true),
                ),
                activeProvider = "openrouter",
            ),
            quotas = mapOf("openrouter" to quota(openRouter), "openai-codex" to quota(codex)),
            profile = "work",
        )
        val loader = ProviderLimitsLoader(
            client = client,
            serverUrl = server,
            publisher = publisher,
            locale = enUS,
            now = { now },
        )

        val result = loader.load()

        assertEquals(listOf("openrouter", "openai-codex"), result.cards.map { it.id })
        assertTrue(result.stale.isEmpty())
        assertEquals(listOf(false, false), client.refreshFlags)

        val snapshot = notNull(file().read())
        assertEquals("work", snapshot.profile)
        assertEquals(listOf("openrouter", "openai-codex"), snapshot.providers.map { it.id })
        assertEquals(1, reloads)
    }

    @Test
    fun `refresh passes refresh to every probe`() = runBlocking {
        val client = StubLimitsClient(
            providers = ProvidersResponse(
                providers = listOf(ProviderSummary(id = "openrouter", hasKey = true)),
                activeProvider = "openrouter",
            ),
            quotas = mapOf("openrouter" to quota(openRouter)),
        )
        val loader = ProviderLimitsLoader(client = client, serverUrl = server, locale = enUS, now = { now })

        loader.load(refresh = true)

        assertEquals(listOf(true), client.refreshFlags)
    }

    @Test
    fun `failed refresh keeps the last card and marks it stale`() = runBlocking {
        val publisher = ProviderLimitsPublisher(file())
        val client = StubLimitsClient(
            providers = ProvidersResponse(
                providers = listOf(
                    ProviderSummary(id = "openai-codex", hasKey = true),
                    ProviderSummary(id = "openrouter", hasKey = true),
                ),
                activeProvider = "openrouter",
            ),
            quotas = mapOf("openrouter" to quota(openRouter), "openai-codex" to quota(codex)),
        )
        val loader = ProviderLimitsLoader(
            client = client,
            serverUrl = server,
            publisher = publisher,
            locale = enUS,
            now = { now },
        )
        val loaded = loader.load().cards

        client.quotas = mapOf("openai-codex" to quota("""{"provider":"openai-codex","status":"unavailable"}"""))
        val refreshed = loader.load(previousCards = loaded, refresh = true)

        assertEquals(loaded, refreshed.cards)
        assertEquals(setOf("openrouter", "openai-codex"), refreshed.stale)
        val snapshot = notNull(file().read())
        assertTrue(snapshot.providers.all { it.isStale })

        client.quotas = mapOf("openrouter" to quota(openRouter), "openai-codex" to quota(codex))
        val recovered = loader.load(previousCards = refreshed.cards, refresh = true)

        assertEquals(listOf("openrouter", "openai-codex"), recovered.cards.map { it.id })
        assertTrue(recovered.stale.isEmpty())
        assertFalse(notNull(file().read()).providers.any { it.isStale })
    }

    @Test
    fun `refresh that no longer qualifies removes the card`() = runBlocking {
        val publisher = ProviderLimitsPublisher(file())
        val client = StubLimitsClient(
            providers = ProvidersResponse(
                providers = listOf(ProviderSummary(id = "openrouter", hasKey = true)),
                activeProvider = "openrouter",
            ),
            quotas = mapOf("openrouter" to quota(openRouter)),
        )
        val loader = ProviderLimitsLoader(
            client = client,
            serverUrl = server,
            publisher = publisher,
            locale = enUS,
            now = { now },
        )
        val loaded = loader.load().cards
        assertFalse(loaded.isEmpty())

        client.quotas = mapOf("openrouter" to quota("""{"provider":"openrouter","status":"no_key"}"""))
        val refreshed = loader.load(previousCards = loaded, refresh = true)

        assertTrue(refreshed.cards.isEmpty())
        assertTrue(refreshed.stale.isEmpty())
        assertTrue(notNull(file().read()).providers.isEmpty())
    }

    @Test
    fun `failing providers call keeps the last cards stale and publishes nothing`() = runBlocking {
        var reloads = 0
        val publisher = ProviderLimitsPublisher(file()) { reloads += 1 }
        val client = StubLimitsClient(
            providers = ProvidersResponse(
                providers = listOf(ProviderSummary(id = "openrouter", hasKey = true)),
                activeProvider = "openrouter",
            ),
            quotas = mapOf("openrouter" to quota(openRouter)),
        )
        val loader = ProviderLimitsLoader(
            client = client,
            serverUrl = server,
            publisher = publisher,
            locale = enUS,
            now = { now },
        )
        val loaded = loader.load().cards

        client.providers = null
        val failed = loader.load(previousCards = loaded, refresh = true)

        assertEquals(loaded, failed.cards)
        assertEquals(setOf("openrouter"), failed.stale)
        assertEquals(1, reloads)
    }

    @Test
    fun `nothing to probe publishes an empty snapshot`() = runBlocking {
        val client = StubLimitsClient(
            providers = ProvidersResponse(
                providers = listOf(ProviderSummary(id = "openai-codex", hasKey = false)),
                activeProvider = "openai-codex",
            ),
            quotas = emptyMap(),
        )
        val loader = ProviderLimitsLoader(
            client = client,
            serverUrl = server,
            publisher = ProviderLimitsPublisher(file()),
            locale = enUS,
            now = { now },
        )

        val result = loader.load()

        assertTrue(result.cards.isEmpty())
        assertTrue(client.refreshFlags.isEmpty())
        assertNotNull(file().read())
        assertTrue(notNull(file().read()).providers.isEmpty())
    }

    private class StubLimitsClient(
        var providers: ProvidersResponse?,
        var quotas: Map<String, ProviderQuotaResponse>,
        var profile: String? = null,
    ) : ProviderLimitsClient {
        val refreshFlags = mutableListOf<Boolean>()

        override suspend fun providers(): ProvidersResponse =
            providers ?: throw IllegalStateException("providers failed")

        override suspend fun providerQuota(provider: String, refresh: Boolean): ProviderQuotaResponse {
            refreshFlags += refresh
            return quotas[provider] ?: throw IllegalStateException("quota failed")
        }

        override suspend fun activeProfile(): String? = profile
    }
}
