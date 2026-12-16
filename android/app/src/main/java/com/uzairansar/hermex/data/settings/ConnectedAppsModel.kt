package com.uzairansar.hermex.data.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The Connected Apps screen's state (iOS `ConnectedAppsModel`, `ConnectedAppsModel.swift:1-175`). */
data class ConnectedAppsState(
    val status: Status = Status.Loading,
    val profiles: List<String> = emptyList(),
    /** The Profile the screen lists and acts on, once the host has named its Profiles. */
    val profile: String? = null,
    /**
     * The app whose connect, cancel or disconnect is in flight. One at a time: each ends in a
     * fresh read, and a second one started meanwhile would act on rows about to change.
     */
    val busyApp: String? = null,
    /** The last action's refusal, for the screen's alert. */
    val actionError: SettingText? = null,
    val query: String = "",
    /** The category chip chosen, nil for All. It filters only the apps not yet connected. */
    val category: String? = null,
) {
    sealed interface Status {
        data object Loading : Status
        data class Loaded(val apps: List<HermesConnectedApp>) : Status
        /** The host has no Connected Apps for this Profile, and says why. */
        data class DeadEnd(val deadEnd: HermesConnectedAppsDeadEnd) : Status
        data class Failed(val message: String) : Status
    }

    /** The apps under one heading, in the order the screen lists them. */
    data class Section(val id: String, val apps: List<HermesConnectedApp>)

    val apps: List<HermesConnectedApp> get() = (status as? Status.Loaded)?.apps.orEmpty()

    /** Every category the catalog names, in alphabetical order, for the chips. */
    val categories: List<String>
        get() = apps.map { it.category }.filter { it.isNotEmpty() }.toSet().sortedWith(compareBy { it.lowercase() })

    /** The apps that have an account, whatever its state, matching the search. */
    val connected: List<HermesConnectedApp> get() = searched.filter { it.accounts.isNotEmpty() }

    /** The apps with no account, matching the search and the chosen chip, by category. */
    val available: List<Section>
        get() {
            val rest = searched.filter { it.accounts.isEmpty() && (category == null || it.category == category) }
            return rest.groupBy { it.category }
                .map { (category, apps) -> Section(category, apps) }
                .sortedWith(compareBy { it.id.lowercase() })
        }

    fun app(id: String): HermesConnectedApp? = apps.firstOrNull { it.id == id }

    private val searched: List<HermesConnectedApp>
        get() {
            val needle = query.trim()
            if (needle.isEmpty()) return apps
            return apps.filter {
                it.name.contains(needle, ignoreCase = true) || it.summary?.contains(needle, ignoreCase = true) == true
            }
        }
}

class ConnectedAppsModel(private val client: ConnectedAppsClient) {
    private val _state = MutableStateFlow(ConnectedAppsState())
    val state: StateFlow<ConnectedAppsState> = _state

    /** Bumped by each read, so only the latest one applies after a Profile switch. */
    private var readSerial = 0

    fun query(query: String) { _state.value = _state.value.copy(query = query) }
    fun category(category: String?) { _state.value = _state.value.copy(category = category) }
    fun clearActionError() { _state.value = _state.value.copy(actionError = null) }

    /**
     * Reads the host's Profiles, keeping the shown one while it still exists and otherwise starting
     * on the default, then that Profile's apps.
     */
    suspend fun load() {
        val current = _state.value
        if (current.status !is ConnectedAppsState.Status.Loaded) {
            _state.value = current.copy(status = ConnectedAppsState.Status.Loading)
        }
        val serial = ++readSerial
        val listed = try {
            client.profiles()
        } catch (error: Throwable) {
            if (serial == readSerial) {
                _state.value = _state.value.copy(status = ConnectedAppsState.Status.Failed(error.message.orEmpty()))
            }
            return
        }
        if (serial != readSerial) return
        val state = _state.value
        val stillThere = state.profile?.let { listed.names.contains(it) } == true
        _state.value = if (stillThere) {
            state.copy(profiles = listed.names)
        } else {
            state.copy(
                profiles = listed.names,
                profile = listed.initial,
                status = ConnectedAppsState.Status.Loading,
            )
        }
        loadApps()
    }

    /**
     * Shows another Profile's apps. Not while an action is in flight: its sign-in would open, and
     * its result land, under a Profile it was not started for.
     */
    suspend fun select(name: String) {
        val current = _state.value
        if (name == current.profile || current.busyApp != null) return
        _state.value = current.copy(
            profile = name,
            category = null,
            status = ConnectedAppsState.Status.Loading,
        )
        loadApps()
    }

    /**
     * Starts [app]'s sign-in, or repairs its broken account, shows the link through [browse], and
     * reads the list again once the browser closes, however it closed. Continue on a waiting row
     * is this too: the host hands back the sign-in that is still open.
     */
    suspend fun connect(app: HermesConnectedApp, browse: suspend (String) -> Unit) {
        act(app) { profile ->
            val repairing = if (app.state == HermesConnectedApp.State.NeedsReconnect) app.accountToRepair else null
            val signIn = client.signIn(profile, app.id, repairing)
            if (signIn is ConnectedAppsSignIn.Link) {
                browse(signIn.url)
                client.finished(profile, signIn.opId)
            }
        }
    }

    /** Gives up on [app]'s unfinished sign-in by removing its pending accounts. */
    suspend fun cancel(app: HermesConnectedApp) {
        act(app) { profile ->
            for (account in app.accounts.filter { it.isPending }) {
                client.remove(account, profile)
            }
        }
    }

    /** Removes one of [app]'s accounts, so Hermes on this host loses that access. */
    suspend fun disconnect(account: HermesConnectedApp.Account, ofApp: HermesConnectedApp) {
        act(ofApp) { profile -> client.remove(account, profile) }
    }

    /**
     * Runs one action on the shown Profile and reads the list again, whether it worked or not: the
     * host's rows are the only truth about what changed.
     */
    private suspend fun act(on: HermesConnectedApp, work: suspend (String) -> Unit) {
        val profile = _state.value.profile ?: return
        if (_state.value.busyApp != null) return
        _state.value = _state.value.copy(busyApp = on.id)
        try {
            work(profile)
        } catch (error: Throwable) {
            if (_state.value.profile == profile) {
                _state.value = _state.value.copy(actionError = messageFor(error))
            }
        } finally {
            _state.value = _state.value.copy(busyApp = null)
        }
        if (_state.value.profile == profile) loadApps()
    }

    private suspend fun loadApps() {
        val profile = _state.value.profile ?: return
        val serial = ++readSerial
        try {
            val apps = client.apps(profile)
            if (serial == readSerial) {
                _state.value = _state.value.copy(status = ConnectedAppsState.Status.Loaded(apps))
            }
        } catch (deadEnd: HermesConnectedAppsDeadEnd) {
            if (serial == readSerial) {
                _state.value = _state.value.copy(status = ConnectedAppsState.Status.DeadEnd(deadEnd))
            }
        } catch (error: Throwable) {
            if (serial == readSerial) {
                _state.value = _state.value.copy(status = ConnectedAppsState.Status.Failed(error.message.orEmpty()))
            }
        }
    }

    /** An action refused for a reason the screen's dead ends already word, in those words. */
    private fun messageFor(error: Throwable): SettingText {
        val deadEnd = error as? HermesConnectedAppsDeadEnd
        return if (deadEnd != null) {
            SettingText.key(deadEnd.explanationKey)
        } else {
            SettingText.raw(error.message.orEmpty())
        }
    }
}
