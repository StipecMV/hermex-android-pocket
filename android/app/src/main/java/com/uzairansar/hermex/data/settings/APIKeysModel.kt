package com.uzairansar.hermex.data.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The API Keys screen's state (iOS `APIKeysModel`, `APIKeysModel.swift:1-96`). */
data class APIKeysState(
    val status: Status = Status.Loading,
    val profiles: List<String> = emptyList(),
    /** The Profile the screen lists and writes to, once the host has named its Profiles. */
    val profile: String? = null,
) {
    sealed interface Status {
        data object Loading : Status
        /** Every key the host knows for the Profile, set or not. */
        data class Loaded(val keys: List<HermesEnvKey>) : Status
        data class Failed(val message: String) : Status
    }

    val isLoaded: Boolean get() = status is Status.Loaded

    /** Every key the host knows for the Profile, for the Add Key picker. */
    val keys: List<HermesEnvKey> get() = (status as? Status.Loaded)?.keys ?: emptyList()

    /** The keys the Profile's `.env` sets, by category. */
    val setSections: List<HermesEnvKey.Section> get() = HermesEnvKey.sections(keys.filter { it.isSet })
}

/**
 * The API Keys screen's state-making (iOS `APIKeysModel`): the host's Profiles, the one shown, and
 * its `.env` keys. Every read goes to the host; nothing is kept past the screen.
 */
class APIKeysModel(
    private val client: EnvironmentClient,
    private val initialProfile: String? = null,
) {
    private val _state = MutableStateFlow(APIKeysState(profile = initialProfile))
    val state: StateFlow<APIKeysState> = _state

    /** Bumped by each read, so only the latest one applies after a Profile switch. */
    private var readSerial = 0

    /**
     * Reads the host's Profiles, keeping the shown one while it still exists and otherwise starting
     * on the default, then that Profile's keys. A newer read or a Profile switch supersedes it, so
     * an overlapping refresh never replaces a later result.
     */
    suspend fun load() {
        if (_state.value.status is APIKeysState.Status.Failed) {
            _state.value = _state.value.copy(status = APIKeysState.Status.Loading)
        }
        val serial = ++readSerial
        val listed = try {
            client.profiles()
        } catch (error: Throwable) {
            if (serial == readSerial) {
                _state.value = _state.value.copy(status = APIKeysState.Status.Failed(error.message.orEmpty()))
            }
            return
        }
        if (serial != readSerial) return
        val current = _state.value
        val wanted = current.profile ?: initialProfile
        val stillThere = wanted?.let { listed.names.contains(it) } == true
        _state.value = if (stillThere) {
            current.copy(profiles = listed.names, profile = wanted)
        } else {
            current.copy(
                profiles = listed.names,
                profile = listed.initial,
                status = APIKeysState.Status.Loading,
            )
        }
        loadKeys()
    }

    suspend fun select(name: String) {
        val current = _state.value
        if (name == current.profile) return
        readSerial += 1
        _state.value = current.copy(profile = name, status = APIKeysState.Status.Loading)
        loadKeys()
    }

    /** Writes [value] to [profile]'s `.env`, then reads the list again. Throws the host's refusal. */
    suspend fun save(name: String, value: String, profile: String) {
        client.set(name, value, profile)
        loadKeys()
    }

    /** Removes [name] from [profile]'s `.env`, then reads the list again. Throws the host's refusal. */
    suspend fun remove(name: String, profile: String) {
        client.remove(name, profile)
        loadKeys()
    }

    private suspend fun loadKeys() {
        val profile = _state.value.profile ?: return
        val serial = ++readSerial
        try {
            val keys = client.keys(profile)
            if (serial == readSerial) {
                _state.value = _state.value.copy(status = APIKeysState.Status.Loaded(keys))
            }
        } catch (error: Throwable) {
            if (serial == readSerial) {
                _state.value = _state.value.copy(status = APIKeysState.Status.Failed(error.message.orEmpty()))
            }
        }
    }
}
