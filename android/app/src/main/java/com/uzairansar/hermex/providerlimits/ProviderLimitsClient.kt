package com.uzairansar.hermex.providerlimits

import com.uzairansar.hermex.core.model.ProviderQuotaResponse
import com.uzairansar.hermex.core.model.ProvidersResponse

/** The reads one Usage limits load needs, so the producer can be tested without a host. */
interface ProviderLimitsClient {
    suspend fun providers(): ProvidersResponse
    suspend fun providerQuota(provider: String, refresh: Boolean): ProviderQuotaResponse
    /** The host's active Profile, which names the snapshot's scope; null when unknown. */
    suspend fun activeProfile(): String? = null
}
