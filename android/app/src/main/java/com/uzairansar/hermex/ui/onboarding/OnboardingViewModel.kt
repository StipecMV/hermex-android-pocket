package com.uzairansar.hermex.ui.onboarding

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.uzairansar.hermex.core.auth.BrowserSignInCancelled
import com.uzairansar.hermex.core.auth.BrowserSignInPresenter
import com.uzairansar.hermex.core.model.AuthStatusResponse
import com.uzairansar.hermex.core.model.SignInMethod
import com.uzairansar.hermex.core.network.CustomHeader
import com.uzairansar.hermex.core.network.parseCustomHeaderLines
import com.uzairansar.hermex.core.runSuspendCatching
import com.uzairansar.hermex.data.connection.SavedHermesSignIn
import com.uzairansar.hermex.data.connection.SavedSignInPolicy
import com.uzairansar.hermex.data.repository.AddServerResult
import com.uzairansar.hermex.data.repository.AuthRepository
import com.uzairansar.hermex.data.repository.AuthState
import com.uzairansar.hermex.data.repository.DetectedHost
import com.uzairansar.hermex.ui.SavedStatePolicy
import com.uzairansar.hermex.ui.WebuiReplacePolicy
import com.uzairansar.hermex.ui.setBoundedString
import com.uzairansar.hermex.ui.settings.AddServerDetection
import com.uzairansar.hermex.ui.settings.AddServerProbe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OnboardingUiState(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val customHeadersText: String = "",
    val isBusy: Boolean = false,
    val message: String? = null,
    val messageIsError: Boolean = false,
    val isPasswordRequired: Boolean = true,
    val isConnected: Boolean = false,
    /** Release the host reported at the last probe; null until it answers with one. */
    val reportedVersion: String? = null,
    /** What the address answered when it is a Hermes dashboard (`AddServerProbe`); empty until then. */
    val detection: AddServerDetection = AddServerDetection(),
    /**
     * The last Connect found a webui server saved at the dashboard's address, which
     * [OnboardingViewModel.connectReplacingWebuiServer] can replace (iOS `offersWebuiReplace`,
     * #1027).
     */
    val offersWebuiReplace: Boolean = false,
    /** The Hermes sign-ins webui servers keep at the detected dashboard's address (#364). */
    val savedSignIns: List<SavedHermesSignIn> = emptyList(),
    /** The saved sign-in the fields were filled from; its copies leave when the address moves. */
    val reusedSignIn: SavedHermesSignIn? = null,
) {
    /** A dashboard asks for its username and password; a webui keeps the password-only form (#434). */
    val showsUsername: Boolean get() = detection.showsUsername

    val showsDashboardPassword: Boolean get() = detection.showsDashboardPassword

    /** The Password | Browser picker, for a detected dashboard offering both (#1539). */
    val offersSignInChoice: Boolean get() = detection.offersSignInChoice

    /** How Connect signs a detected dashboard in (Password, Browser or Open), or the default. */
    val signInMethod: SignInMethod get() = detection.signInMethod

    /** The password row: only a dashboard password sign-in, or a webui that asked for one. */
    val showsPasswordField: Boolean
        get() = if (detection.isDashboard) detection.signInMethod == SignInMethod.Password else isPasswordRequired

    /** iOS's warning when the dashboard has no sign-in (`auth_required: false`, #1314). */
    val openDashboardWarning: String? get() = detection.openDashboardWarning

    /** iOS's "This server signs in through your browser." hint (#708). */
    val browserHint: String? get() = detection.browserHint

    /** "Hermes <release>" under the address once a dashboard answered (iOS `statusLine`). */
    val versionLine: String? get() = detection.versionLine

    /** iOS's submit title: "Sign In with Browser" for browser sign-in, otherwise Connect here. */
    val submitTitle: String
        get() = if (detection.isDashboard) AddServerProbe.submitTitle(detection) else "Connect"
}

/**
 * The Connect screen's submit rule, pure so it is JVM-testable (#434; iOS
 * `OnboardingViewModel.canSubmit`): a webui needs only its address, a detected dashboard needs the
 * username and password of its password sign-in, and a host whose only sign-in this build cannot
 * complete never submits.
 */
object OnboardingConnectPolicy {
    fun canSubmit(state: OnboardingUiState): Boolean {
        if (state.serverUrl.isBlank()) return false
        val detection = state.detection
        if (!detection.isDashboard) return true
        return AddServerProbe.canSubmit(detection, state.serverUrl, state.username, state.password)
    }
}

/** What one Connect tap did (#434): signed in, or found a dashboard that still needs its username. */
private sealed interface OnboardingConnectOutcome {
    data class Connected(val version: String?) : OnboardingConnectOutcome
    data class DashboardDetected(val host: DetectedHost) : OnboardingConnectOutcome

    /**
     * A saved server at the dashboard's address stopped the tap (iOS `addHermesServer`'s saved
     * check, #1027): a webui server offers Replace…, a Hermes server says it is configured.
     */
    data class SavedAtAddress(val message: String, val offersReplace: Boolean) : OnboardingConnectOutcome
}

class OnboardingViewModel(
    private val authRepository: AuthRepository,
    private val savedStateHandle: SavedStateHandle? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<OnboardingUiState> = _state

    fun updateServerUrl(value: String) = _state.update {
        val boundedValue = SavedStatePolicy.boundedInput(value)
        savedStateHandle?.setBoundedString(SAVED_SERVER_URL, boundedValue)
        // An edit to the address forgets what the old one answered — kind, sign-ins, release —
        // and takes the credentials typed for it along (iOS `forgetProbe`): a credential written
        // for one host never goes out to another.
        val detection = AddServerProbe.afterEdit(it.detection, boundedValue)
        val forgotProbe = detection != it.detection
        val reused = it.reusedSignIn
        val keepReused = reused != null && SavedSignInPolicy.addressStillMatches(boundedValue, reused)
        val dropReused = reused != null && !keepReused
        it.copy(
            serverUrl = boundedValue,
            detection = detection,
            username = if (forgotProbe || (dropReused && it.username == reused.connection.username)) "" else it.username,
            password = if (forgotProbe || (dropReused && it.password == reused.connection.password)) "" else it.password,
            customHeadersText = if (dropReused && it.customHeadersText == SavedSignInPolicy.headersText(reused.connection)) {
                ""
            } else {
                it.customHeadersText
            },
            message = null,
            messageIsError = false,
            isPasswordRequired = true,
            offersWebuiReplace = if (forgotProbe) false else it.offersWebuiReplace,
            savedSignIns = if (forgotProbe) emptyList() else it.savedSignIns,
            reusedSignIn = if (keepReused) reused else null,
        )
    }

    fun updateUsername(value: String) = _state.update {
        it.copy(username = SavedStatePolicy.boundedInput(value), message = null, messageIsError = false)
    }

    fun updatePassword(value: String) = _state.update {
        it.copy(password = value, message = null, messageIsError = false)
    }

    fun updateCustomHeadersText(value: String) = _state.update {
        it.copy(customHeadersText = value, message = null, messageIsError = false)
    }

    /** The Password | Browser picker's choice (#1539); an error from the other method goes with the change. */
    fun updateSignInMethod(method: SignInMethod) = _state.update { current ->
        val updated = AddServerProbe.selectSignInMethod(current.detection, method)
        if (updated == current.detection) {
            current
        } else {
            current.copy(detection = updated, message = null, messageIsError = false)
        }
    }

    /**
     * Copies a saved webui server's Hermes sign-in into the dashboard fields (iOS
     * `OnboardingViewModel.useSavedSignIn`, #364): username, password and headers. Connect
     * still signs in once; the new server gets its own record.
     */
    fun useSavedSignIn(signIn: SavedHermesSignIn) {
        if (_state.value.isBusy) return
        _state.update {
            it.copy(
                username = signIn.connection.username,
                password = signIn.connection.password,
                customHeadersText = SavedSignInPolicy.headersText(signIn.connection),
                reusedSignIn = signIn,
                message = null,
                messageIsError = false,
            )
        }
    }

    fun testConnection() {
        val snapshot = _state.value
        val headers = parseHeadersOrShowMessage(snapshot.customHeadersText) ?: return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true, message = null, messageIsError = false) }
            runSuspendCatching { authRepository.probeServer(snapshot.serverUrl, headers) }
                .onSuccess { detected ->
                    if (detected != null) {
                        reportDashboard(detected, snapshot.serverUrl)
                        return@onSuccess
                    }
                    // An address with a path that is not a Hermes dashboard stops here rather
                    // than trying the webui at the root (iOS #1890).
                    AuthRepository.pathNotDashboardMessage(snapshot.serverUrl)?.let { message ->
                        _state.update { it.copy(isBusy = false, message = message, messageIsError = true) }
                        return@onSuccess
                    }
                    runSuspendCatching { authRepository.testConnection(snapshot.serverUrl, headers) }
                        .onSuccess { probe -> reportWebui(probe.status, probe.version) }
                        .onFailure { error ->
                            _state.update {
                                it.copy(
                                    isBusy = false,
                                    message = error.message ?: "Connection failed.",
                                    messageIsError = true,
                                )
                            }
                        }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isBusy = false,
                            message = error.message ?: "Connection failed.",
                            messageIsError = true,
                        )
                    }
                }
        }
    }

    fun connect() = connect(replacingWebuiServer = false, browser = null)

    fun connect(browser: BrowserSignInPresenter?) = connect(replacingWebuiServer = false, browser = browser)

    /**
     * The confirmed Replace a saved webui server at a dashboard's address offers
     * (`offersWebuiReplace`): signs in to the dashboard and swaps the saved webui server for it
     * (iOS `connect(authManager:replacingWebuiServer:)`, #1027).
     */
    fun connectReplacingWebuiServer() = connect(replacingWebuiServer = true, browser = null)

    fun connectReplacingWebuiServer(browser: BrowserSignInPresenter?) =
        connect(replacingWebuiServer = true, browser = browser)

    private fun connect(replacingWebuiServer: Boolean, browser: BrowserSignInPresenter?) {
        val snapshot = _state.value
        // A detected dashboard (Test Connection answered) signs in with what the screen holds:
        // opening a saved server here skipped the typed credentials and the Browser method and
        // bounced to onboarding again when that server's old session had expired.
        if (!snapshot.detection.isDashboard && openSavedDashboard(snapshot.serverUrl)) return
        val headers = parseHeadersOrShowMessage(snapshot.customHeadersText) ?: return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    isBusy = true,
                    message = null,
                    messageIsError = false,
                    offersWebuiReplace = false,
                )
            }
            runSuspendCatching { connectOrDetect(snapshot, headers, replacingWebuiServer, browser) }
                .onSuccess { outcome ->
                    when (outcome) {
                        is OnboardingConnectOutcome.Connected -> _state.update {
                            it.copy(isBusy = false, isConnected = true, reportedVersion = outcome.version)
                        }
                        is OnboardingConnectOutcome.DashboardDetected -> {
                            _state.update { it.copy(isBusy = false) }
                            reportDashboard(outcome.host, snapshot.serverUrl)
                        }
                        is OnboardingConnectOutcome.SavedAtAddress -> _state.update {
                            it.copy(
                                isBusy = false,
                                message = outcome.message,
                                messageIsError = true,
                                offersWebuiReplace = outcome.offersReplace,
                            )
                        }
                    }
                }
                .onFailure { error ->
                    if (error is BrowserSignInCancelled) {
                        _state.update { it.copy(isBusy = false) }
                        return@onFailure
                    }
                    val message = error.message ?: "Sign in failed."
                    _state.update {
                        it.copy(
                            isBusy = false,
                            message = message,
                            messageIsError = true,
                            isPasswordRequired = it.isPasswordRequired ||
                                message.contains("password", ignoreCase = true),
                        )
                    }
                }
        }
    }

    /**
     * One Connect tap's work (#434): a webui is signed in through `configure`; a dashboard is
     * probed first so the username and password fields appear, then signed in through
     * `addDashboardServer` (iOS `OnboardingViewModel.signInHermes`), or through
     * `replaceWebuiServer` once the saved webui server at its address is confirmed for replacement.
     */
    private suspend fun connectOrDetect(
        snapshot: OnboardingUiState,
        headers: List<CustomHeader>,
        replacingWebuiServer: Boolean,
        browser: BrowserSignInPresenter?,
    ): OnboardingConnectOutcome {
        if (!snapshot.detection.isDashboard) {
            val host = authRepository.probeServer(snapshot.serverUrl, headers)
            if (host == null) {
                AuthRepository.pathNotDashboardMessage(snapshot.serverUrl)?.let { message ->
                    throw IllegalArgumentException(message)
                }
                return OnboardingConnectOutcome.Connected(
                    authRepository.configure(snapshot.serverUrl, snapshot.password, headers).serverVersion,
                )
            }
            return OnboardingConnectOutcome.DashboardDetected(host)
        }
        // A saved server at the address stops here, before any sign-in (iOS `addHermesServer`'s
        // saved check, #1027): a webui server offers Replace…, a Hermes server says it is
        // configured and is never replaced.
        val saved = WebuiReplacePolicy.savedServer(snapshot.serverUrl, authRepository.servers.value.servers)
        // Only a saved webui server stops the add (Replace… offer). A saved dashboard at the
        // address is signed in again with the typed credentials: its old session may have
        // expired, and "already configured" left the screen with no way forward.
        if (saved != null && WebuiReplacePolicy.isWebui(saved) && !WebuiReplacePolicy.canReplace(saved, replacingWebuiServer)) {
            return if (WebuiReplacePolicy.offersReplace(saved)) {
                OnboardingConnectOutcome.SavedAtAddress(WebuiReplacePolicy.OfferMessage, offersReplace = true)
            } else {
                OnboardingConnectOutcome.SavedAtAddress(WebuiReplacePolicy.AlreadyConfiguredMessage, offersReplace = false)
            }
        }
        val result = if (saved == null) {
            authRepository.addDashboardServer(
                serverUrlString = snapshot.serverUrl,
                username = snapshot.username,
                password = snapshot.password,
                customHeaders = headers,
                signInMethod = snapshot.detection.signInMethod,
                browser = browser,
            )
        } else {
            authRepository.replaceWebuiServer(
                serverUrlString = snapshot.serverUrl,
                username = snapshot.username,
                password = snapshot.password,
                customHeaders = headers,
                signInMethod = snapshot.detection.signInMethod,
                browser = browser,
            )
        }
        return when (result) {
            is AddServerResult.Added -> OnboardingConnectOutcome.Connected(result.account.serverVersion)
            is AddServerResult.NeedsDashboardSignIn -> OnboardingConnectOutcome.DashboardDetected(result.host)
            AddServerResult.NeedsPassword -> throw IllegalArgumentException("Enter the server password.")
        }
    }

    /** A dashboard answered: its fields, release, and why this build may not sign in to it. */
    private fun reportDashboard(host: DetectedHost, address: String) {
        val detection = AddServerProbe.detected(host, address)
        val openWarning = detection.openDashboardWarning
        val savedSignIns = if (SignInMethod.Password in host.signInMethods) {
            authRepository.savedHermesSignInsAt(address)
        } else {
            emptyList()
        }
        _state.update {
            it.copy(
                isBusy = false,
                detection = detection,
                reportedVersion = host.version,
                message = openWarning ?: detection.unsupportedCopy
                    ?: if (detection.signInMethod == SignInMethod.Password) "Connection ok. Password required." else null,
                messageIsError = openWarning != null || detection.isUnsupported,
                savedSignIns = savedSignIns,
                reusedSignIn = null,
            )
        }
    }

    private fun reportWebui(status: AuthStatusResponse, version: String?) {
        // Same rule as `AuthRepository.configure`/`addServer` (iOS `AuthManager
        // .unsupportedSignInMessage(for:)`, #3): auth on with password auth explicitly off is
        // passkeys, single sign-on or a proxy that didn't authorize this request — never ask for a
        // password, and say which one it is. A server that already signed this client in (trusted
        // header proxy) has no password to demand either (iOS `passwordValidationMessage`).
        val unsupported = AuthRepository.unsupportedSignInMessage(status)
        val needsPassword = status.authEnabled != false &&
            status.passwordAuthEnabled != false &&
            !status.isAlreadySignedIn
        _state.update {
            it.copy(
                isBusy = false,
                reportedVersion = version,
                message = unsupported ?: if (needsPassword) {
                    "Connection ok. Password required."
                } else {
                    "Connection ok. Password not required."
                },
                messageIsError = unsupported != null,
                isPasswordRequired = needsPassword,
            )
        }
    }

    /**
     * Onboarding has no server switcher, so a saved dashboard's address switches to it from
     * Connect with no probe or sign-in (iOS `opensSavedHermesServer`, #1331). The host's release
     * is re-read from `/health` after the switch (#546): a record saved before the pin, or a
     * host upgraded since, would otherwise keep an old or missing release for Settings' Version
     * row. The switch never waits on that read; Settings reads it again on its own load.
     */
    private fun openSavedDashboard(typedAddress: String): Boolean {
        val saved = OnboardingSavedServerPolicy.savedDashboardServer(
            typedAddress = typedAddress,
            servers = authRepository.servers.value.servers,
        ) ?: return false
        viewModelScope.launch {
            authRepository.activate(saved.id)
            _state.update { it.copy(isBusy = false, isConnected = true) }
            runSuspendCatching { authRepository.refreshServerVersion(saved.id) }
        }
        return true
    }

    private fun parseHeadersOrShowMessage(text: String) =
        runCatching { parseCustomHeaderLines(text) }
            .onFailure {
                _state.update {
                    it.copy(
                        message = "Could not parse custom headers.",
                        messageIsError = true,
                    )
                }
            }
            .getOrNull()

    private fun initialState(): OnboardingUiState {
        val authState = authRepository.state.value
        val savedServer = (authState as? AuthState.LoggedOut)?.server?.toString().orEmpty()
        val activeServerId = authRepository.servers.value.activeServerId
        val savedHeaders = activeServerId
            ?.let(authRepository::customHeaders)
            .orEmpty()
            .joinToString("\n") { header -> "${header.name}: ${header.value}" }
        // A runtime 401 signs a webui server out and the Connect screen says why (iOS
        // `OnboardingViewModel(initialErrorMessage:)` from `AuthManager.lastErrorMessage`, #368).
        val sessionExpired = authRepository.sessionExpired.value
        return OnboardingUiState(
            serverUrl = SavedStatePolicy.boundedInput(
                savedStateHandle?.get<String>(SAVED_SERVER_URL) ?: savedServer,
            ),
            customHeadersText = savedHeaders,
            message = if (sessionExpired) "Your session expired. Sign in again." else null,
            messageIsError = sessionExpired,
        )
    }

    private companion object {
        const val SAVED_SERVER_URL = "onboarding_server_url"
    }
}
