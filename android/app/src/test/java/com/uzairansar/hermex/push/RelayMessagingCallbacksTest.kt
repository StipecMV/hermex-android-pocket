package com.uzairansar.hermex.push

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The guard and the delegation [RelayMessagingService] puts around Firebase (#110).
 *
 * The service class itself needs the vendor SDK and an Android runtime, so what is asserted
 * here is everything it does *around* the vendor call: a config-less build returns
 * [RelayMessagingCallbackOutcome.TransportUnavailable] without touching the container, a real
 * payload reaches the intake unchanged, a minted token reaches the registrar, and a throw from
 * either path becomes [RelayMessagingCallbackOutcome.Failed] instead of killing the process.
 */
class RelayMessagingCallbacksTest {
    private val notified = RelayPushIntakeDecision.Notified(
        serverKey = "server-1",
        destination = RelayPushDestination("server-1", "session-1"),
    )

    /** A transport whose two callbacks are the test's own lambdas, and which records calls. */
    private class FakeEndpoint(
        private val receive: (Map<String, String>) -> RelayPushIntakeDecision = {
            error("onMessageReceived was not expected")
        },
        private val mint: suspend (String) -> RelayPushTokenDecision = {
            error("onNewToken was not expected")
        },
    ) : RelayMessagingEndpoint {
        val messages = mutableListOf<Map<String, String>>()
        val tokens = mutableListOf<String>()

        override fun onMessageReceived(data: Map<String, String>): RelayPushIntakeDecision {
            messages += data
            return receive(data)
        }

        override suspend fun onNewToken(token: String): RelayPushTokenDecision {
            tokens += token
            return mint(token)
        }
    }

    private fun callbacks(
        ready: () -> Boolean = { true },
        endpoint: () -> RelayMessagingEndpoint?,
    ) = RelayMessagingCallbacks(ready = ready, endpoint = endpoint)

    @Test
    fun aBuildWithoutFirebaseDoesNothingAtAll() {
        var containerTouched = false
        val subject = callbacks(
            ready = { false },
            endpoint = {
                containerTouched = true
                error("a config-less build must not read the container")
            },
        )

        val message = subject.onMessageReceived(mapOf("install_hash" to "abc"))
        val token = runBlocking { subject.onNewToken("fcm-token-1") }

        assertEquals(RelayMessagingCallbackOutcome.TransportUnavailable, message)
        assertEquals(RelayMessagingCallbackOutcome.TransportUnavailable, token)
        assertFalse("nothing may be read when Firebase is not initialised", containerTouched)
    }

    @Test
    fun aReadyFlagThatThrowsIsTreatedAsUnavailable() {
        val subject = callbacks(
            ready = { throw IllegalStateException("FirebaseApp is not initialised") },
            endpoint = { error("the endpoint must not be asked") },
        )

        assertEquals(
            RelayMessagingCallbackOutcome.TransportUnavailable,
            subject.onMessageReceived(emptyMap()),
        )
    }

    @Test
    fun aBuildWithNoContainerIsUnavailable() {
        val subject = callbacks(endpoint = { null })

        assertEquals(
            RelayMessagingCallbackOutcome.TransportUnavailable,
            subject.onMessageReceived(mapOf("install_hash" to "abc")),
        )
        assertEquals(
            RelayMessagingCallbackOutcome.TransportUnavailable,
            runBlocking { subject.onNewToken("fcm-token-1") },
        )
    }

    @Test
    fun aContainerThatThrowsIsUnavailable() {
        val subject = callbacks(endpoint = { throw IllegalStateException("container not created") })

        assertEquals(
            RelayMessagingCallbackOutcome.TransportUnavailable,
            subject.onMessageReceived(mapOf("install_hash" to "abc")),
        )
    }

    @Test
    fun aMessageReachesTheIntakeUnchanged() {
        val endpoint = FakeEndpoint(receive = { notified })
        val data = mapOf("install_hash" to "abc", "session_id" to "session-1", "source" to "bot")

        val outcome = callbacks(endpoint = { endpoint }).onMessageReceived(data)

        assertEquals(RelayMessagingCallbackOutcome.MessageReceived(notified), outcome)
        assertEquals("the relay's map is passed verbatim", listOf(data), endpoint.messages)
    }

    @Test
    fun aTokenReachesTheRegistrar() {
        val forwarded = RelayPushTokenDecision.Forwarded(
            mapOf("server-1" to PushRegistrationOutcome.Registered("fcm-token-1")),
        )
        val endpoint = FakeEndpoint(mint = { forwarded })

        val outcome = runBlocking { callbacks(endpoint = { endpoint }).onNewToken("fcm-token-1") }

        assertEquals(RelayMessagingCallbackOutcome.TokenReceived(forwarded), outcome)
        assertEquals(listOf("fcm-token-1"), endpoint.tokens)
    }

    @Test
    fun aThrowFromTheReceivePathIsReportedNotPropagated() {
        val endpoint = FakeEndpoint(receive = { throw IllegalStateException("sink exploded") })

        val outcome = callbacks(endpoint = { endpoint }).onMessageReceived(emptyMap())

        assertEquals(RelayMessagingCallbackOutcome.Failed, outcome)
    }

    @Test
    fun aThrowFromTheTokenPathIsReportedNotPropagated() {
        val endpoint = FakeEndpoint(mint = { throw IllegalStateException("registrar exploded") })

        val outcome = runBlocking { callbacks(endpoint = { endpoint }).onNewToken("fcm-token-1") }

        assertEquals(RelayMessagingCallbackOutcome.Failed, outcome)
    }

    @Test
    fun theRealSeamBehindTheGuardStillDrawsTheBanner() {
        val sink = RecordingSink()
        val messaging = RelayMessagingIntake(
            intake = RelayPushIntake.of(PushPairingStore(MemorySecrets()), sink),
            tokenRefresh = RelayPushTokenRefresh { emptyMap() },
        )

        val outcome = callbacks(endpoint = { messaging })
            .onMessageReceived(mapOf("install_hash" to "abc"))

        assertTrue(outcome is RelayMessagingCallbackOutcome.MessageReceived)
        assertTrue(
            "a payload naming no stored install is dropped, never thrown",
            (outcome as RelayMessagingCallbackOutcome.MessageReceived).decision is
                RelayPushIntakeDecision.Dropped,
        )
        assertTrue(sink.posted.isEmpty())
    }

    private class RecordingSink : RelayPushNotificationSink {
        val posted = mutableListOf<Map<String, String>>()

        override fun post(data: Map<String, String>) {
            posted += data
        }
    }
}
