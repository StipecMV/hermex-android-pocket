package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.network.CustomHeader
import com.uzairansar.hermex.data.connection.BotAddressError
import com.uzairansar.hermex.data.connection.BotConnection
import com.uzairansar.hermex.data.connection.BotConnectionAddress
import com.uzairansar.hermex.data.connection.SavedHermesSignIn
import com.uzairansar.hermex.data.connection.SavedSignInPolicy
import com.uzairansar.hermex.data.repository.AuthRepository
import com.uzairansar.hermex.data.secure.BotConnectionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import okhttp3.HttpUrl

/** One dashboard connect attempt, handed to the production sign-in seam (iOS `BotTransport.connect`). */
data class BotConnectionConnectRequest(
    val server: HttpUrl,
    val address: String,
    val username: String,
    val password: String,
    val name: String,
    val headers: List<CustomHeader>,
)

/** The form's observable state (iOS `BotConnectionSetup` properties). */
data class BotConnectionFormState(
    val isServerSignIn: Boolean = false,
    val name: String = "",
    val address: String = "",
    val username: String = "",
    val password: String = "",
    val headers: List<CustomHeader> = emptyList(),
    val saved: BotConnection? = null,
    val errorMessage: String? = null,
    val addressError: BotAddressError? = null,
    /** Sign-ins webui servers keep at exactly the typed address (iOS `savedSignIns`). */
    val savedSignIns: List<SavedHermesSignIn> = emptyList(),
    val reusedSignIn: SavedHermesSignIn? = null,
    val isConnecting: Boolean = false,
) {
    /** The root Connect would use for the typed text, or null while it doesn't parse. */
    val addressPreview: String?
        get() = runCatching { BotConnectionAddress.absoluteString(BotConnection.address(address)) }.getOrNull()

    val canConnect: Boolean
        get() {
            if (isConnecting) return false
            val hasAddress = isServerSignIn || address.trim().isNotEmpty()
            return hasAddress && username.trim().isNotEmpty() && password.isNotEmpty()
        }

    /** Remove is offered for a saved side connection, never for a server's own sign-in. */
    val offersRemoval: Boolean get() = saved != null && !isServerSignIn
}

/**
 * The "Connect to your dashboard" form state (iOS `BotConnectionSetup`, `BotConnectionView.swift`).
 * It keeps the stored password loaded so typing replaces it and Connect alone retries as is, saves
 * the connection under its server after a verified sign-in, and offers saved sign-ins from other
 * webui servers at the same parsed address to reuse (#364).
 */
class BotConnectionSetup(
    val server: HttpUrl,
    private val connector: suspend (BotConnectionConnectRequest) -> BotConnection,
    private val store: BotConnectionStore,
    private val savedSignInsFor: (HttpUrl) -> List<SavedHermesSignIn> = { emptyList() },
    val isServerSignIn: Boolean = false,
    private val discard: suspend (BotConnection) -> Unit = {},
    initialError: String? = null,
    private val onSaved: () -> Unit = {},
) {
    constructor(
        server: HttpUrl,
        authRepository: AuthRepository,
        isServerSignIn: Boolean = false,
        error: String? = null,
        discard: suspend (BotConnection) -> Unit = {},
        onSaved: () -> Unit = {},
    ) : this(
        server = server,
        connector = { request ->
            authRepository.verifyBotConnection(
                serverUrlString = BotConnectionAddress.absoluteString(server),
                addressText = request.address,
                username = request.username,
                password = request.password,
                name = request.name,
                customHeaders = request.headers,
            )
        },
        store = authRepository.botConnectionStore,
        savedSignInsFor = { address -> authRepository.savedHermesSignInsAt(address) },
        isServerSignIn = isServerSignIn,
        discard = discard,
        initialError = error,
        onSaved = onSaved,
    )

    private val _state = MutableStateFlow(
        BotConnectionFormState(isServerSignIn = isServerSignIn, errorMessage = initialError),
    )
    val state: StateFlow<BotConnectionFormState> = _state

    val saved: BotConnection? get() = _state.value.saved

    var name: String
        get() = _state.value.name
        set(value) {
            updateName(value)
        }
    var address: String
        get() = _state.value.address
        set(value) {
            updateAddress(value)
        }
    var username: String
        get() = _state.value.username
        set(value) {
            updateUsername(value)
        }
    var password: String
        get() = _state.value.password
        set(value) {
            updatePassword(value)
        }
    var headers: List<CustomHeader>
        get() = _state.value.headers
        set(value) {
            updateHeaders(value)
        }
    val savedSignIns: List<SavedHermesSignIn> get() = _state.value.savedSignIns
    val reusedSignIn: SavedHermesSignIn? get() = _state.value.reusedSignIn
    val isConnecting: Boolean get() = _state.value.isConnecting

    fun updateName(value: String) {
        _state.update { it.copy(name = value) }
    }

    fun updateAddress(value: String) {
        if (isServerSignIn) return
        val current = _state.value
        var next = current.copy(address = value, addressError = null)
        val reused = current.reusedSignIn
        if (reused != null && !SavedSignInPolicy.addressStillMatches(value, reused)) {
            // An edit that makes the text parse elsewhere takes the reused copies out.
            if (next.username == reused.connection.username) next = next.copy(username = "")
            if (next.password == reused.connection.password) next = next.copy(password = "")
            val secrets = reused.connection.headers.orEmpty()
                .map { it.value }
                .filter { it.isNotEmpty() }
                .toSet()
            next = next.copy(
                headers = next.headers.filterNot { it.value in secrets },
                reusedSignIn = null,
            )
        }
        val signIns = if (isServerSignIn) emptyList() else savedSignInsAt(value, current.saved?.id)
        _state.value = next.copy(savedSignIns = signIns)
    }

    fun updateUsername(value: String) {
        _state.update { it.copy(username = value) }
    }

    fun updatePassword(value: String) {
        _state.update { it.copy(password = value) }
    }

    fun updateHeaders(value: List<CustomHeader>) {
        _state.update { it.copy(headers = value) }
    }

    /** Reads the saved record once; the stored password stays loaded so Connect alone retries as is. */
    fun load() {
        try {
            val loaded = store.load(server)
            _state.update { current ->
                val address = if (isServerSignIn) {
                    BotConnectionAddress.absoluteString(server)
                } else {
                    loaded?.address ?: ""
                }
                current.copy(
                    saved = loaded,
                    name = loaded?.name ?: "",
                    address = address,
                    username = loaded?.username ?: "",
                    password = loaded?.password ?: "",
                    headers = loaded?.headers ?: emptyList(),
                    reusedSignIn = null,
                    savedSignIns = if (isServerSignIn) emptyList() else savedSignInsAt(address, loaded?.id),
                )
            }
        } catch (_: Throwable) {
            _state.update { it.copy(errorMessage = "Could not read saved sign-in details.") }
        }
    }

    /**
     * Copies a webui server's saved Hermes sign-in into the form (iOS `useSavedSignIn`): the
     * username, password and headers. Connect still signs in once and gets its own record.
     */
    fun useSavedSignIn(signIn: SavedHermesSignIn) {
        val current = _state.value
        if (current.isConnecting || isServerSignIn) return
        _state.update {
            it.copy(
                username = signIn.connection.username,
                password = signIn.connection.password,
                headers = signIn.connection.headers.orEmpty(),
                reusedSignIn = signIn,
                errorMessage = null,
                addressError = null,
            )
        }
    }

    /**
     * Signs in and saves the form's sign-in under [server] (iOS `BotConnectionSetup.connect` →
     * `commit`). Parsing failures stay visible before a client exists; the stored password can
     * be sent unchanged when only Connect is tapped. [onSaved] runs once the record is saved.
     */
    suspend fun connect(replacingHost: Boolean = false): Boolean {
        val snapshot = _state.value
        if (snapshot.isConnecting) return false
        _state.update { it.copy(isConnecting = true, errorMessage = null, addressError = null) }
        val url: HttpUrl
        try {
            url = if (isServerSignIn) server else BotConnection.address(snapshot.address)
        } catch (error: BotAddressError) {
            _state.update {
                it.copy(
                    isConnecting = false,
                    errorMessage = error.englishMessage,
                    addressError = error,
                )
            }
            return false
        }
        val request = BotConnectionConnectRequest(
            server = server,
            address = BotConnectionAddress.absoluteString(url),
            username = snapshot.username.trim(),
            password = snapshot.password,
            name = snapshot.name.trim(),
            headers = snapshot.headers,
        )
        val old = snapshot.saved
        val candidate = try {
            connector(request)
        } catch (error: CancellationException) {
            _state.update { it.copy(isConnecting = false) }
            throw error
        } catch (error: BotAddressError) {
            _state.update {
                it.copy(
                    isConnecting = false,
                    errorMessage = error.englishMessage,
                    addressError = error,
                )
            }
            return false
        } catch (error: Throwable) {
            _state.update {
                it.copy(
                    isConnecting = false,
                    errorMessage = error.message ?: "Could not connect.",
                )
            }
            return false
        }
        try {
            store.save(candidate, server)
        } catch (error: CancellationException) {
            _state.update { it.copy(isConnecting = false) }
            throw error
        } catch (_: Throwable) {
            _state.update {
                it.copy(
                    isConnecting = false,
                    errorMessage = "Could not save sign-in details on this device.",
                )
            }
            return false
        }
        val shownAddress = if (isServerSignIn) BotConnectionAddress.absoluteString(server) else candidate.address
        _state.update {
            it.copy(
                isConnecting = false,
                saved = candidate,
                name = candidate.name,
                address = shownAddress,
                username = candidate.username,
                password = candidate.password,
                headers = candidate.headers.orEmpty(),
                reusedSignIn = null,
                savedSignIns = if (isServerSignIn) emptyList() else savedSignInsAt(shownAddress, candidate.id),
                errorMessage = null,
                addressError = null,
            )
        }
        if (old != null && old.id != candidate.id) {
            runCatching { discard(old) }
        }
        onSaved()
        return true
    }

    /** Removes the saved side connection (iOS `BotConnectionSetup.remove`). */
    suspend fun remove(): Boolean {
        val snapshot = _state.value
        if (snapshot.isConnecting) return false
        _state.update { it.copy(isConnecting = true, errorMessage = null, addressError = null) }
        val old = snapshot.saved
        try {
            store.remove(server)
        } catch (error: CancellationException) {
            _state.update { it.copy(isConnecting = false) }
            throw error
        } catch (_: Throwable) {
            _state.update { it.copy(isConnecting = false, errorMessage = "Could not remove saved sign-in details.") }
            return false
        }
        _state.update {
            it.copy(
                isConnecting = false,
                saved = null,
                name = "",
                username = "",
                password = "",
                headers = emptyList(),
                reusedSignIn = null,
                savedSignIns = if (isServerSignIn) emptyList() else savedSignInsAt(it.address, null),
            )
        }
        if (old != null) runCatching { discard(old) }
        return true
    }

    fun cancel() {
        _state.update { it.copy(isConnecting = false) }
    }

    private fun savedSignInsAt(address: String, ownConnectionId: String?): List<SavedHermesSignIn> {
        val parsed = runCatching { BotConnection.address(address) }.getOrNull() ?: return emptyList()
        return savedSignInsFor(parsed).filterNot { it.connection.id == ownConnectionId }
    }

    companion object {
        /** Generic setup prompt copied to the clipboard (iOS `BotConnectionSetup.prompt`). */
        const val prompt =
            "Help me connect the Hermex Android app to my existing Hermes dashboard for Bots and notifications. " +
                "Hermex already connects to hermes-webui, but this is a separate direct dashboard connection.\n\n" +
                "Inspect this machine's Hermes installation and current dashboard/Desktop setup first. Check the " +
                "installed version's supported setup instructions and whether its dashboard supports username/password " +
                "sign-in and Bot chats. Reuse the backend and Profile storage already used by my bots; do not start a " +
                "second backend against the same storage.\n\n" +
                "Find the dashboard address reachable from my Android device, including scheme and port, and the " +
                "sign-in username. A localhost address only works on this machine, so ask whether I use LAN, " +
                "Tailscale/VPN or an existing HTTPS tunnel when needed. Do not assume the WebUI address or login is " +
                "the dashboard's.\n\n" +
                "Tell me whether I should use my existing dashboard password. Do not print secrets, invent credentials " +
                "or claim to recover a hashed password. If setup or a password reset is needed, explain the exact " +
                "changes and ask me before changing credentials, starting/restarting services, installing anything, " +
                "or changing network exposure. Help me set up the supported connection after I approve.\n\n" +
                "Finish with the Hermes address and username to enter in Hermex, where to obtain or set the password, " +
                "and any remaining steps. Do not claim the device can connect until reachability and authenticated " +
                "dashboard access have been checked."
    }
}
