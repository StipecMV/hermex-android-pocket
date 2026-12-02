package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.data.secure.SecretStore
import com.uzairansar.hermex.push.FakeRelay
import com.uzairansar.hermex.push.MemorySecrets
import com.uzairansar.hermex.push.PushDeviceIdentity
import com.uzairansar.hermex.push.PushDeviceRegistrar
import com.uzairansar.hermex.push.PushPairing
import com.uzairansar.hermex.push.PushPairingState
import com.uzairansar.hermex.push.PushPairingStore
import com.uzairansar.hermex.push.PushRelayEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one construction `AppContainer.pushSession` performs (#123): a server with a pairing
 * document gets the registrar that reads it; a server without one — or a build whose secure
 * store did not open — gets the inert session, never a crash.
 *
 * `AppContainer` itself needs an `Application`, so this asserts the pure decision it delegates
 * to (`HermesPushPairingSession.forServer`) with the same store and registrar it passes: the
 * document in `MemorySecrets`, a real `PushDeviceRegistrar` over the recording relay.
 */
class HermesPushSessionConstructionTest {
    private val serverKey = "https://hermes.example.test"
    private val installKey = "0123456789abcdef".repeat(4)
    private val previewKey = "a2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2s="
    private val instance = "a".repeat(32)

    private val secrets = MemorySecrets()
    private val store = PushPairingStore(secrets)
    private val registrar = PushDeviceRegistrar(
        store = store,
        relay = FakeRelay(),
        identity = PushDeviceIdentity(
            applicationId = "sk.stipecmv.hermex.pocket",
            environment = PushRelayEnvironment.Production,
            appInstanceId = instance,
        ),
    )

    private fun pairing() = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = installKey,
        previewKey = previewKey,
    ).withRegisteredToken("token-1", instance)

    private fun session(store: PushPairingStore? = this.store) =
        HermesPushPairingSession.forServer(
            serverKey = serverKey,
            store = store,
            registrar = { registrar },
        )

    @Test
    fun aStoredPairingGetsTheRegistrarThatDrawsIt() {
        store.save(serverKey, pairing())

        val session = session()

        assertTrue("a stored document must produce the registrar", session is HermesPushPairingSession.Registrar)
        val state = session.state.value
        assertTrue("the first frame must be the stored pairing", state is PushPairingState.Paired)
        assertEquals(
            "https://relay.example.test",
            (state as PushPairingState.Paired).pairing.relayUrl,
        )
        assertTrue("a paired phone can always be turned off", session.teardownAvailable)
        assertFalse("no providers passed in, so no enable run is offered", session.deviceRegistrationAvailable)
    }

    @Test
    fun aServerWithNoDocumentIsUnpaired() {
        val session = session()

        assertTrue(session is HermesPushPairingSession.Registrar)
        assertEquals(PushPairingState.Unpaired, session.state.value)
    }

    @Test
    fun withoutAStoreTheScreenGetsTheInertSession() {
        val session = session(store = null)

        assertTrue(session is HermesPushPairingSession.Unavailable)
        assertEquals(PushPairingState.Unpaired, session.state.value)
        assertFalse(session.teardownAvailable)
    }

    @Test
    fun aStoreThatCannotBeReadAlsoFallsBackToTheInertSession() {
        // `AppContainer` builds the store from the container's one `AndroidSecretStore`, which
        // is replaced by `UnavailableSecretStore` when the Keystore will not open. Reading the
        // document then throws, and the settings screen must still draw.
        val unreadable = PushPairingStore(
            object : SecretStore {
                override fun getString(key: String): String? = error("Secure storage is unavailable.")
                override fun putString(key: String, value: String) = error("Secure storage is unavailable.")
                override fun remove(key: String) = error("Secure storage is unavailable.")
                override fun clearPrefix(prefix: String) = error("Secure storage is unavailable.")
                override fun update(transform: (Map<String, String>) -> Map<String, String>) =
                    error("Secure storage is unavailable.")
            },
        )

        val session = session(store = unreadable)

        assertTrue(session is HermesPushPairingSession.Unavailable)
    }
}
