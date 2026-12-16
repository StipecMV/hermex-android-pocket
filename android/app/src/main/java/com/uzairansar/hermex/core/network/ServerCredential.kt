package com.uzairansar.hermex.core.network

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

/**
 * What a signed-in Hermes dashboard request carries besides its saved headers and cookie jar
 * (iOS `HermesConnection.Credential`, HermesMobile v2.2.0):
 *
 * - [Bearer] is a browser sign-in's access token from `/auth/native/token` or
 *   `/auth/native/refresh`, sent as `Authorization: Bearer`.
 * - [PageToken] is an open dashboard's session token read from its page (`#1314`), sent as
 *   `X-Hermes-Session-Token`, never `Authorization`, which a proxy's basic auth may hold.
 */
sealed interface ServerCredential {
    val token: String

    data class Bearer(override val token: String) : ServerCredential
    data class PageToken(override val token: String) : ServerCredential
}

/** The header an open dashboard's page token travels in (iOS `HermesHeaders.sessionTokenName`). */
const val HERMES_SESSION_TOKEN_HEADER = "X-Hermes-Session-Token"

/**
 * Attaches the connection's current credential to same-origin requests. A provider returns null
 * while no credential is held (a password dashboard, or before a sign-in); it is read per
 * request so a refreshed token reaches every client built for the same server.
 */
class SameOriginCredentialInterceptor(
    private val baseUrl: HttpUrl,
    private val credentialProvider: () -> ServerCredential?,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.isSameOriginAs(baseUrl)) return chain.proceed(request)
        val credential = credentialProvider() ?: return chain.proceed(request)
        val builder = request.newBuilder()
        when (credential) {
            is ServerCredential.Bearer ->
                builder.header("Authorization", "Bearer ${credential.token}")
            is ServerCredential.PageToken ->
                builder.header(HERMES_SESSION_TOKEN_HEADER, credential.token)
        }
        return chain.proceed(builder.build())
    }

    private fun HttpUrl.isSameOriginAs(other: HttpUrl): Boolean =
        scheme == other.scheme && host.equals(other.host, ignoreCase = true) && port == other.port
}
