package com.uzairansar.hermex.ui.panels

import com.uzairansar.hermex.providerlimits.ProviderLimitCard
import com.uzairansar.hermex.providerlimits.ProviderLimitProbe
import com.uzairansar.hermex.providerlimits.ProviderLimitsClient
import com.uzairansar.hermex.providerlimits.providerQuotaSelection
import com.uzairansar.hermex.widget.ProviderLimitsPublisher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.Instant
import java.util.Locale

data class ProviderLimitsLoadResult(
    val cards: List<ProviderLimitCard>,
    val stale: Set<String>,
)

/**
 * The producer half of the Limits widget (#433, iOS `InsightsViewModel.loadLimits`): reads
 * `/api/providers`, probes `/api/provider/quota` for the keyed candidates in selection order, and
 * hands the cards to [ProviderLimitsPublisher]. Deliberately separate from the analytics load: a
 * cold account-limits probe can take several seconds upstream, and the chart must never wait on
 * it. Failures never surface as an analytics error; a failed probe keeps the card it had and marks
 * it stale (#1408).
 */
class ProviderLimitsLoader(
    private val client: ProviderLimitsClient,
    private val serverUrl: String,
    private val publisher: ProviderLimitsPublisher? = null,
    private val translate: (String) -> String = { it },
    private val locale: Locale = Locale.getDefault(),
    private val now: () -> Instant = { Instant.now() },
) {
    suspend fun load(
        previousCards: List<ProviderLimitCard> = emptyList(),
        refresh: Boolean = false,
    ): ProviderLimitsLoadResult {
        // Android's Panels screen has no Profile argument; the snapshot's Profile is the host's
        // active one (`/api/profiles.active`). A failed read leaves it empty rather than failing
        // the limits load.
        val profile = try {
            client.activeProfile()?.trim().orEmpty()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            ""
        }
        // Taken before the first quota read, so a server switch meanwhile drops this load.
        val ticket = publisher?.ticket(ProviderLimitsPublisher.Scope(serverUrl, profile))

        val selection = try {
            providerQuotaSelection(client.providers())
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            // Nothing to correct the cards with: keep them, but say they may be old.
            return ProviderLimitsLoadResult(previousCards, previousCards.map { it.id }.toSet())
        }

        if (selection.isEmpty()) {
            if (ticket != null) publisher.publish(emptyList(), emptySet<String>(), ticket, now())
            return ProviderLimitsLoadResult(emptyList(), emptySet())
        }

        val fetchedAt = now()
        val responses = coroutineScope {
            selection.map { provider ->
                async {
                    try {
                        client.providerQuota(provider, refresh)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (_: Throwable) {
                        null
                    }
                }
            }.awaitAll()
        }

        val cards = mutableListOf<ProviderLimitCard>()
        val stale = mutableSetOf<String>()
        selection.forEachIndexed { index, provider ->
            val response = responses[index]
            val probe = if (response == null) {
                ProviderLimitProbe.Failed
            } else {
                ProviderLimitProbe.from(provider, response, fetchedAt, translate, locale)
            }
            when (probe) {
                is ProviderLimitProbe.Card -> cards += probe.card
                ProviderLimitProbe.Gone -> Unit
                ProviderLimitProbe.Failed -> {
                    val previous = previousCards.firstOrNull { it.id == provider }
                    if (previous != null) {
                        cards += previous
                        stale += provider
                    }
                }
            }
        }

        if (ticket != null) publisher.publish(cards, stale, ticket, now())
        return ProviderLimitsLoadResult(cards, stale)
    }
}
