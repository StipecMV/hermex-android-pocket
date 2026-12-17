package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.network.CustomHeader
import com.uzairansar.hermex.data.connection.BotAddressError
import com.uzairansar.hermex.data.connection.BotConnection
import com.uzairansar.hermex.data.connection.SavedHermesSignIn
import com.uzairansar.hermex.data.secure.BotConnectionStore
import com.uzairansar.hermex.data.secure.SecretStore
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS `BotConnectionView`/`BotConnectionSetup`: stored password kept so typing replaces it and
 * Connect alone retries as is, saved sign-in state, error handling, and #364 reuse at the same
 * parsed address.
 */
class BotConnectionSetupTest {
    private val server = "https://webui.example:8787/".toHttpUrl()
    private val store = BotConnectionStore(MemorySecretStore())

    private fun saved(password: String = "saved") = BotConnection(
        id = "old-id",
        name = "Home",
        address = "https://hermes.example:9119",
        username = "me",
        password = password,
        installID = "install-1",
    )

    @Test
    fun storedPasswordStaysLoadedSoConnectAloneRetriesAsIs() = runBlocking {
        store.save(saved(), server)
        val calls = mutableListOf<BotConnectionConnectRequest>()
        var savedCallbacks = 0
        val setup = BotConnectionSetup(
            server = server,
            connector = { request ->
                calls += request
                BotConnection(
                    id = "new-id",
                    name = request.name,
                    address = request.address,
                    username = request.username,
                    password = request.password,
                    hermesVersion = "0.23.5",
                )
            },
            store = store,
            onSaved = { savedCallbacks++ },
        )

        setup.load()
        assertEquals("saved", setup.password)
        assertEquals("me", setup.username)
        assertTrue(setup.state.value.canConnect)

        // Connect alone, with no edit, sends the stored password unchanged.
        assertTrue(setup.connect())
        assertEquals(1, calls.size)
        assertEquals("saved", calls.single().password)
        assertEquals("https://hermes.example:9119", calls.single().address)
        assertEquals(1, savedCallbacks)
        assertEquals("new-id", setup.saved?.id)
        assertEquals("0.23.5", store.load(server)?.hermesVersion)

        // Typing replaces the stored password.
        setup.updatePassword("typed")
        assertTrue(setup.connect())
        assertEquals("typed", calls.last().password)
        assertEquals("typed", store.load(server)?.password)
    }

    @Test
    fun addressParseFailureIsVisibleBeforeAnyClientExists() = runBlocking {
        var connectorCalls = 0
        val setup = BotConnectionSetup(
            server = server,
            connector = {
                connectorCalls++
                error("must not connect")
            },
            store = store,
        )
        setup.updateAddress("host/a//not-supported")
        setup.updateUsername("me")
        setup.updatePassword("secret")

        assertFalse(setup.connect())

        assertEquals(0, connectorCalls)
        val error = setup.state.value.addressError
        assertTrue(error is BotAddressError.Invalid)
        assertEquals(error?.englishMessage, setup.state.value.errorMessage)
        assertFalse(setup.isConnecting)
    }

    @Test
    fun anAddressUnderAUrlPathIsAcceptedAndPreviewedWithItsPrefix() {
        val setup = BotConnectionSetup(
            server = server,
            connector = { error("unused") },
            store = store,
        )
        setup.updateAddress("hermes.example:9119/hermes")

        assertNull(setup.state.value.addressError)
        assertEquals("https://hermes.example:9119/hermes", setup.state.value.addressPreview)
    }

    @Test
    fun savedSignInAtSameAddressFillsTheFormAndLeavesWhenTheAddressMoves() {
        val side = BotConnection(
            id = "side-id",
            name = "Side",
            address = "https://hermes.example:9119",
            username = "me",
            password = "saved",
            installID = "install-1",
            headers = listOf(CustomHeader("CF-Access-Client-Id", "id.access")),
        )
        val savedSignIn = SavedHermesSignIn(serverName = "Studio Mac", connection = side)
        val setup = BotConnectionSetup(
            server = server,
            connector = { error("unused") },
            store = store,
            savedSignInsFor = { address ->
                if (address.toString().startsWith("https://hermes.example:9119")) listOf(savedSignIn) else emptyList()
            },
        )
        setup.updateAddress("HERMES.example:9119")

        assertEquals(listOf(savedSignIn), setup.savedSignIns)
        setup.useSavedSignIn(savedSignIn)
        assertEquals(savedSignIn, setup.reusedSignIn)
        assertEquals("me", setup.username)
        assertEquals("saved", setup.password)
        assertEquals(side.headers, setup.headers)
        assertTrue(setup.state.value.canConnect)

        // Same parsed address with different spelling keeps the copies.
        setup.updateAddress("https://hermes.example:9119/login")
        assertEquals("saved", setup.password)
        assertNotNull(setup.reusedSignIn)

        // Any other parsed address drops them, including headers renamed or not.
        setup.updateAddress("https://other.example")
        assertNull(setup.reusedSignIn)
        assertEquals("", setup.username)
        assertEquals("", setup.password)
        assertTrue(setup.headers.isEmpty())
        assertTrue(setup.savedSignIns.isEmpty())
    }

    @Test
    fun loadReportsUnreadableSavedDetailsAndRemoveDeletesTheRecord() = runBlocking {
        val secretStore = MemorySecretStore()
        val brokenStore = BotConnectionStore(secretStore)
        val setup = BotConnectionSetup(
            server = server,
            connector = { error("unused") },
            store = brokenStore,
        )
        // No record: load is silent, Connect stays off until both fields are filled.
        setup.load()
        assertNull(setup.saved)
        assertFalse(setup.state.value.canConnect)

        brokenStore.save(saved(), server)
        setup.load()
        assertNotNull(setup.saved)
        assertTrue(setup.state.value.offersRemoval)

        assertTrue(setup.remove())
        assertNull(setup.saved)
        assertNull(brokenStore.load(server))
        assertFalse(setup.state.value.offersRemoval)

        // A corrupt saved record leaves the form saying so rather than crashing.
        secretStore.putString(
            BotConnectionStore.KEY_PREFIX + "https://webui.example:8787",
            "{not json",
        )
        setup.load()
        assertEquals("Could not read saved sign-in details.", setup.state.value.errorMessage)
    }

    @Test
    fun aHermesServersOwnSignInFixesItsAddressAndOffersNoRemove() {
        val hermes = "https://hermes.example:9119".toHttpUrl()
        val setup = BotConnectionSetup(
            server = hermes,
            connector = { error("unused") },
            store = BotConnectionStore(MemorySecretStore()),
            isServerSignIn = true,
        )
        setup.load()
        assertEquals("https://hermes.example:9119", setup.address)
        setup.updateAddress("https://elsewhere.example")
        assertEquals("https://hermes.example:9119", setup.address)
    }
}

private class MemorySecretStore : SecretStore {
    private val values = mutableMapOf<String, String>()

    override fun getString(key: String): String? = values[key]

    override fun putString(key: String, value: String) {
        values[key] = value
    }

    override fun remove(key: String) {
        values.remove(key)
    }

    override fun clearPrefix(prefix: String) {
        values.keys.filter { it.startsWith(prefix) }.forEach(values::remove)
    }

    override fun update(transform: (Map<String, String>) -> Map<String, String>) {
        val updated = transform(values.toMap())
        values.clear()
        values.putAll(updated)
    }
}
