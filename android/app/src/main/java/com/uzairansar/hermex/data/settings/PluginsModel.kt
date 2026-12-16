package com.uzairansar.hermex.data.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonElement

/** One Profile and plugin key a toggle or restart is tracked by. */
data class PluginsTarget(val profile: String, val key: String)

/**
 * The Plugins screen's state and state-making (iOS `PluginsModel`, `PluginsModel.swift:1-602`): the
 * host's Profiles, the one shown, its plugins, and the host's catalog. Every read goes to the host
 * and nothing outlives the screen. A change shows only what the host then reports, nothing is
 * retried, and a restart is always a separate confirmed action.
 */
data class PluginsState(
    val status: Status = Status.Loading,
    val profiles: List<String> = emptyList(),
    /** The Profile the screen lists and acts on, once the host has named its Profiles. */
    val profile: String? = null,
    val notice: Notice? = null,
    val isRestarting: Boolean = false,
    val tab: Tab = Tab.Installed,
    val query: String = "",
    val filter: Filter = Filter.All,
    /** The Discover category, or nil for all of them. */
    val discoverCategory: String? = null,
    val pendingToggle: PendingToggle? = null,
    /** A user install waiting for the user to confirm its removal. */
    val pendingRemoval: HermesPlugin? = null,
    val catalog: CatalogState = CatalogState.Idle,
    val setup: PluginSetup? = null,
    val updateReview: UpdateReview? = null,
    /** Each toggle on its way to the host and the state it asked for. */
    val toggling: Map<PluginsTarget, Boolean> = emptyMap(),
    /** The plugins whose last change the host said needs a restart, until one is requested. */
    val awaitingRestart: Set<PluginsTarget> = emptySet(),
) {
    sealed interface Status {
        data object Loading : Status
        data class Loaded(val plugins: List<HermesPlugin>) : Status
        data class Failed(val message: SettingText) : Status
    }

    enum class Filter {
        All, Enabled, Off, Updates, Yours;

        fun includes(plugin: HermesPlugin): Boolean = when (this) {
            All -> true
            Enabled -> plugin.isEnabled
            Off -> !plugin.isEnabled
            Updates -> plugin.hasUpdate
            Yours -> !plugin.isBundled
        }

        val titleKey: String
            get() = when (this) {
                All -> "All"
                Enabled -> "Enabled"
                Off -> "Off"
                Updates -> "Updates"
                Yours -> "Yours"
            }
    }

    enum class GroupKind {
        Updates, Yours, Bundled;

        val titleKey: String
            get() = when (this) {
                Updates -> "Updates"
                Yours -> "Yours"
                Bundled -> "Bundled"
            }
    }

    /** One titled group of rows. A plugin is in only the first group it fits. */
    data class Group(val kind: GroupKind, val plugins: List<HermesPlugin>)

    /** A toggle waiting for the user's answer to its warning. */
    data class PendingToggle(val plugin: HermesPlugin, val turningOn: Boolean, val warning: SettingText)

    /** What the screen last learned about a change on the shown Profile. */
    sealed interface Notice {
        data class Reported(val text: SettingText) : Notice
        data class Refused(val text: SettingText) : Notice
        /** The connection dropped or the host went quiet, so the change may or may not have applied. */
        data class Unconfirmed(val text: SettingText) : Notice
    }

    enum class Tab { Installed, Discover }

    sealed interface CatalogState {
        data object Idle : CatalogState
        data object Loading : CatalogState
        data class Loaded(val catalog: HermesPluginCatalog) : CatalogState
        data class Failed(val message: SettingText) : CatalogState
    }

    /** What the install sheet's field resolves to. */
    sealed interface InstallReview {
        data object None : InstallReview
        data object Invalid : InstallReview
        data class Repo(val identifier: String) : InstallReview
        data class Catalog(val entry: HermesCatalogEntry) : InstallReview
        /** A catalog name that isn't listed. It's never reinterpreted as a repository. */
        data class NotInCatalog(val name: String) : InstallReview
        /** A name Nous took out of the catalog, with its reason. */
        data class Removed(val name: String, val reason: String) : InstallReview
        data object LoadingCatalog : InstallReview
        data class CatalogUnavailable(val message: SettingText) : InstallReview
    }

    /** How an install ended for the sheet that asked. */
    sealed interface InstallResult {
        /** The sheet can close, and the list shows what the host reported or that it's unconfirmed. */
        data object Finished : InstallResult
        /** The host says this plugin is already there, the only case that offers Replace. */
        data class AlreadyExists(val message: String) : InstallResult
        data class Refused(val message: String) : InstallResult
    }

    /** An update the host held back until the user reads why. */
    data class UpdateReview(
        val plugin: HermesPlugin,
        val profile: String,
        val reason: Reason,
        /** Already accepted, so a scan after a consent keeps that answer. */
        val acceptedCapabilities: Boolean,
    ) {
        sealed interface Reason {
            data class NewAbilities(val abilities: List<String>) : Reason
            data class Scan(val canOverride: Boolean, val findings: List<HermesPluginUpdate.Finding>) : Reason
        }
    }

    /** The keys a plugin installed just now needs before it can run. */
    data class PluginSetup(val profile: String, val name: String, val keys: List<String>)

    val plugins: List<HermesPlugin> get() = (status as? Status.Loaded)?.plugins ?: emptyList()

    val needsRestart: Boolean get() = awaitingRestart.any { it.profile == profile }

    fun count(of: Filter): Int = plugins.count { of.includes(it) }

    /** The rows the filter and search leave, grouped as the screen lists them. */
    val groups: List<Group>
        get() {
            val needle = query.trim()
            val shown = plugins.filter { plugin ->
                filter.includes(plugin) && (
                    needle.isEmpty() || listOf(plugin.name, plugin.key, plugin.summary).any {
                        it.contains(needle, ignoreCase = true)
                    }
                    )
            }
            val updates = shown.filter { it.hasUpdate }
            val others = shown.filter { !it.hasUpdate }
            return listOf(
                Group(GroupKind.Updates, updates),
                Group(GroupKind.Yours, others.filter { !it.isBundled }),
                Group(GroupKind.Bundled, others.filter { it.isBundled }),
            ).filter { it.plugins.isNotEmpty() }
        }

    /** Whether [plugin]'s row reads as on: what a toggle in flight asked for, else what the host said. */
    fun isOn(plugin: HermesPlugin): Boolean =
        profile?.let { toggling[PluginsTarget(it, plugin.key)] } ?: plugin.isEnabled

    fun isToggling(plugin: HermesPlugin): Boolean =
        profile?.let { toggling.containsKey(PluginsTarget(it, plugin.key)) } == true

    /** What Discover lists now, or nothing until the catalog arrives. */
    val discoverGroups: List<PluginDiscoverGroup>
        get() = (catalog as? CatalogState.Loaded)?.catalog?.groups(query, discoverCategory).orEmpty()

    val discoverCategories: List<String>
        get() = (catalog as? CatalogState.Loaded)?.catalog?.categories.orEmpty()

    /**
     * The catalog entries on the shown Profile, or nil until its list is read, which is no time to
     * offer an install. The catalog's own `installed` field isn't used, because its route reads only
     * the dashboard's Profile.
     */
    val installedCatalogNames: Set<String>?
        get() = (status as? Status.Loaded)?.plugins?.let { list -> list.map { it.catalogName ?: it.name }.toSet() }

    /** Why Nous took [plugin] out of the catalog, once the catalog has arrived. */
    fun removalReason(plugin: HermesPlugin): String? {
        if (plugin.isBundled) return null
        val loaded = (catalog as? CatalogState.Loaded)?.catalog ?: return null
        return loaded.removalReasons[plugin.catalogName ?: plugin.name]
    }
}

class PluginsModel(private val client: PluginsClient) {
    private val _state = MutableStateFlow(PluginsState())
    val state: StateFlow<PluginsState> = _state

    private var stakes = HermesPluginStakes()
    /** Bumped by each read, so only the latest one applies after a Profile switch. */
    private var readSerial = 0
    /** Bumped by each change the host confirms, so a read that left before it goes out again. */
    private var changeSerial = 0
    private var catalogLoadSerial = 0
    private var catalogInFlight = false

    /** Reads the host's Profiles, keeping the shown one while it still exists and otherwise starting on the default. */
    suspend fun load() {
        val current = _state.value
        if (current.status is PluginsState.Status.Failed) {
            _state.value = current.copy(status = PluginsState.Status.Loading)
        }
        val serial = ++readSerial
        val listed = try {
            client.profiles()
        } catch (error: Throwable) {
            if (serial == readSerial) {
                _state.value = _state.value.copy(status = PluginsState.Status.Failed(messageFor(error)))
            }
            return
        }
        if (serial != readSerial) return
        val state = _state.value
        val stillThere = state.profile?.let { listed.names.contains(it) } == true
        _state.value = state.copy(profiles = listed.names)
        if (!stillThere) show(listed.initial)
        read()
    }

    suspend fun select(name: String) {
        if (name == _state.value.profile) return
        show(name)
        read()
    }

    fun selectTab(tab: PluginsState.Tab) {
        val current = _state.value
        if (current.tab == tab) return
        _state.value = current.copy(tab = tab, query = "")
    }

    fun query(query: String) { _state.value = _state.value.copy(query = query) }
    fun filter(filter: PluginsState.Filter) { _state.value = _state.value.copy(filter = filter) }
    fun discoverCategory(category: String?) {
        _state.value = _state.value.copy(discoverCategory = category)
    }

    /** The row's switch: one that needs a warning waits for the answer, any other applies at once. */
    suspend fun requestToggle(plugin: HermesPlugin, turningOn: Boolean) {
        if (_state.value.isToggling(plugin)) return
        val warning = stakes.warning(plugin, turningOn)
        if (warning != null) {
            _state.value = _state.value.copy(
                pendingToggle = PluginsState.PendingToggle(plugin, turningOn, warning),
            )
        } else {
            apply(plugin, turningOn)
        }
    }

    fun cancelPendingToggle() { _state.value = _state.value.copy(pendingToggle = null) }

    /** The user accepted the pending toggle's warning. */
    suspend fun confirmPendingToggle() {
        val pending = _state.value.pendingToggle ?: return
        _state.value = _state.value.copy(pendingToggle = null)
        apply(pending.plugin, pending.turningOn)
    }

    /**
     * The catalog, read once while the screen is open. A failed read can be tried again, and a
     * load already in flight or already loaded is not started again.
     */
    suspend fun loadCatalog() {
        val current = _state.value
        if (catalogInFlight || current.catalog is PluginsState.CatalogState.Loaded) return
        catalogInFlight = true
        val serial = ++catalogLoadSerial
        _state.value = _state.value.copy(catalog = PluginsState.CatalogState.Loading)
        try {
            val catalog = client.catalog()
            if (serial == catalogLoadSerial) {
                _state.value = _state.value.copy(catalog = PluginsState.CatalogState.Loaded(catalog))
            }
        } catch (_: Throwable) {
            if (serial == catalogLoadSerial) {
                _state.value = _state.value.copy(
                    catalog = PluginsState.CatalogState.Failed(
                        SettingText.key("This host's catalog isn't available. You can still install from a repository."),
                    ),
                )
            }
        } finally {
            catalogInFlight = false
        }
    }

    /** Resolves the install field against the catalog. A removal reason wins. */
    fun review(input: PluginInstallInput): PluginsState.InstallReview = when (input) {
        PluginInstallInput.Empty -> PluginsState.InstallReview.None
        PluginInstallInput.Invalid -> PluginsState.InstallReview.Invalid
        is PluginInstallInput.Repo -> PluginsState.InstallReview.Repo(input.identifier)
        is PluginInstallInput.CatalogName -> when (val catalog = _state.value.catalog) {
            PluginsState.CatalogState.Idle, PluginsState.CatalogState.Loading -> PluginsState.InstallReview.LoadingCatalog
            is PluginsState.CatalogState.Failed -> PluginsState.InstallReview.CatalogUnavailable(catalog.message)
            is PluginsState.CatalogState.Loaded -> {
                val reason = catalog.catalog.removalReasons[input.name]
                if (reason != null) {
                    PluginsState.InstallReview.Removed(input.name, reason)
                } else {
                    catalog.catalog.entries[input.name]
                        ?.let { PluginsState.InstallReview.Catalog(it) }
                        ?: PluginsState.InstallReview.NotInCatalog(input.name)
                }
            }
        }
    }

    fun isTooNew(entry: HermesCatalogEntry): Boolean = entry.isTooNew(client.hostVersion)

    /** One catalog entry by name once the catalog has arrived. */
    fun catalogEntry(name: String?): HermesCatalogEntry? =
        name?.let { (_state.value.catalog as? PluginsState.CatalogState.Loaded)?.catalog?.entries?.get(it) }

    /** The catalog names on the shown Profile, or nil until its list is read. */
    fun installedNamesOrNull(): Set<String>? = _state.value.installedCatalogNames

    /**
     * Installs on [profile], which the sheet fixed when it opened, then reads the list again.
     * Nothing here retries: `replace` comes only from the user answering AlreadyExists, and a lost
     * reply ends as an unconfirmed notice.
     */
    suspend fun install(
        source: HermesPluginSource,
        profile: String,
        replace: Boolean,
        enable: Boolean,
    ): PluginsState.InstallResult {
        return try {
            val install = client.install(source, profile, replace, enable)
            val target = PluginsTarget(profile, install.name)
            _state.value = _state.value.let { state ->
                state.copy(
                    awaitingRestart = if (install.change.needsRestart) state.awaitingRestart + target else state.awaitingRestart - target,
                )
            }
            changeSerial += 1
            if (_state.value.profile == profile) {
                _state.value = _state.value.copy(
                    notice = PluginsState.Notice.Reported(report(install, profile)),
                    setup = if (install.missingKeys.isEmpty()) {
                        null
                    } else {
                        PluginsState.PluginSetup(profile, install.name, install.missingKeys)
                    },
                    awaitingRestart = _state.value.awaitingRestart,
                )
                read()
            }
            PluginsState.InstallResult.Finished
        } catch (refused: HostCallRefusal) {
            // The plugin can be on disk after a refused enable, so the list is read either way.
            if (_state.value.profile == profile) read()
            val message = refused.message.orEmpty()
            if (message.contains("already exists")) {
                PluginsState.InstallResult.AlreadyExists(message)
            } else {
                PluginsState.InstallResult.Refused(message)
            }
        } catch (_: Throwable) {
            if (_state.value.profile == profile) {
                _state.value = _state.value.copy(
                    notice = PluginsState.Notice.Unconfirmed(
                        SettingText.key(
                            "The server didn't confirm the install of %@. This list shows what it reports now, so check it before trying again.",
                            nameOf(source),
                        ),
                    ),
                )
                read()
            }
            PluginsState.InstallResult.Finished
        }
    }

    /** Writes one key the setup asked for, then takes it off the list. Throws the host's refusal. */
    suspend fun saveKey(name: String, value: String) {
        val setup = _state.value.setup ?: return
        client.saveKey(name, value, setup.profile)
        // Tells the host, so a server that couldn't connect without this key tries again. The key is
        // written by then, so a failed follow-up isn't a failed save.
        try {
            client.saveSettings(setup.name, emptyMap(), setup.profile)
        } catch (_: Throwable) {
            // Best effort, as iOS `try?`.
        }
        val current = _state.value.setup ?: return
        if (current.profile != setup.profile || current.name != setup.name) return
        _state.value = _state.value.copy(
            notice = PluginsState.Notice.Reported(SettingText.key("%@ is saved on %@.", name, setup.profile)),
            setup = current.copy(keys = current.keys.filter { it != name }).let { updated ->
                if (updated.keys.isEmpty()) null else updated
            },
        )
    }

    fun dismissSetup() { _state.value = _state.value.copy(setup = null) }

    /** Updates one plugin, on the Profile shown when it was asked for. */
    suspend fun update(plugin: HermesPlugin) {
        val profile = _state.value.profile ?: return
        update(plugin, profile, acceptCapabilities = false, acceptCaution = false)
    }

    private suspend fun update(plugin: HermesPlugin, profile: String, acceptCapabilities: Boolean, acceptCaution: Boolean) {
        val target = PluginsTarget(profile, plugin.key)
        if (_state.value.toggling.containsKey(target)) return
        _state.value = _state.value.copy(
            toggling = _state.value.toggling + (target to plugin.isEnabled),
            notice = null,
        )
        try {
            val update = client.update(plugin.key, profile, acceptCapabilities, acceptCaution)
            when (update) {
                is HermesPluginUpdate.Finished -> {
                    val change = update.change
                    _state.value = _state.value.let { state ->
                        state.copy(
                            awaitingRestart = if (change.needsRestart) state.awaitingRestart + target else state.awaitingRestart,
                        )
                    }
                    changeSerial += 1
                    if (_state.value.profile == profile) {
                        _state.value = _state.value.copy(
                            notice = PluginsState.Notice.Reported(report(change, plugin.name, profile)),
                        )
                        read()
                    }
                }
                is HermesPluginUpdate.NeedsConsent -> if (_state.value.profile == profile) {
                    _state.value = _state.value.copy(
                        updateReview = PluginsState.UpdateReview(
                            plugin = plugin,
                            profile = profile,
                            reason = PluginsState.UpdateReview.Reason.NewAbilities(update.newAbilities),
                            acceptedCapabilities = acceptCapabilities,
                        ),
                    )
                }
                is HermesPluginUpdate.BlockedByScan -> if (_state.value.profile == profile) {
                    _state.value = _state.value.copy(
                        updateReview = PluginsState.UpdateReview(
                            plugin = plugin,
                            profile = profile,
                            reason = PluginsState.UpdateReview.Reason.Scan(update.canOverride, update.findings),
                            acceptedCapabilities = acceptCapabilities,
                        ),
                    )
                }
            }
        } catch (refused: HostCallRefusal) {
            if (_state.value.profile == profile) {
                _state.value = _state.value.copy(notice = PluginsState.Notice.Refused(SettingText.raw(refused.message.orEmpty())))
            }
        } catch (_: Throwable) {
            if (_state.value.profile == profile) {
                _state.value = _state.value.copy(
                    notice = PluginsState.Notice.Unconfirmed(
                        SettingText.key("The server didn't confirm the update of %@. This list shows what it reports now.", plugin.name),
                    ),
                )
                read()
            }
        } finally {
            _state.value = _state.value.copy(toggling = _state.value.toggling - target)
        }
    }

    /**
     * The user accepted [review], the one on their screen. It answers only that review, on its own
     * Profile: anything newer hasn't been read, and a scan that can't be overridden can't be accepted.
     */
    suspend fun accept(review: PluginsState.UpdateReview) {
        val current = _state.value
        if (current.updateReview != review || review.profile != current.profile) return
        val acceptsCaution = when (val reason = review.reason) {
            is PluginsState.UpdateReview.Reason.NewAbilities -> false
            is PluginsState.UpdateReview.Reason.Scan -> {
                if (!reason.canOverride) return
                true
            }
        }
        _state.value = _state.value.copy(updateReview = null)
        update(
            review.plugin,
            review.profile,
            acceptCapabilities = review.acceptedCapabilities || !acceptsCaution,
            acceptCaution = acceptsCaution,
        )
    }

    fun dismissUpdateReview() { _state.value = _state.value.copy(updateReview = null) }

    /**
     * Saves changed settings for [plugin] on the shown Profile. Answers the host's refusal for the
     * form to show, or nil when the notice has said everything.
     */
    suspend fun saveSettings(plugin: HermesPlugin, values: Map<String, JsonElement>): SettingText? {
        val profile = _state.value.profile ?: return null
        return try {
            val row = client.saveSettings(plugin.key, values, profile)
            changeSerial += 1
            if (_state.value.profile != profile) return null
            _state.value = _state.value.copy(
                notice = PluginsState.Notice.Reported(
                    SettingText.key("%@'s settings are saved on %@.", plugin.name, profile),
                ),
            )
            if (row != null) replace(row) else read()
            null
        } catch (refused: HostCallRefusal) {
            SettingText.raw(refused.message.orEmpty())
        } catch (_: Throwable) {
            if (_state.value.profile != profile) return null
            _state.value = _state.value.copy(
                notice = PluginsState.Notice.Unconfirmed(
                    SettingText.key("The server didn't confirm the settings for %@. This page shows what it reports now.", plugin.name),
                ),
            )
            read()
            null
        }
    }

    /**
     * Writes or removes [plugin]'s secret field's `.env` value, then tells the host, which
     * reconnects anything that reads it, and reads the list for whether it's set. Throws the host's
     * refusal of the write for the form to show.
     */
    suspend fun setSecret(env: String, value: String?, ofPlugin: HermesPlugin) {
        val profile = _state.value.profile ?: return
        if (value != null) {
            client.saveKey(env, value, profile)
        } else {
            client.removeKey(env, profile)
        }
        try {
            client.saveSettings(ofPlugin.key, emptyMap(), profile)
        } catch (_: Throwable) {
            // The value is written by then, so a failed follow-up isn't one.
        }
        if (_state.value.profile != profile) return
        _state.value = _state.value.copy(
            notice = PluginsState.Notice.Reported(
                if (value == null) {
                    SettingText.key("%@ is removed from %@.", env, profile)
                } else {
                    SettingText.key("%@ is saved on %@.", env, profile)
                },
            ),
        )
        read()
    }

    fun requestRemoval(plugin: HermesPlugin) { _state.value = _state.value.copy(pendingRemoval = plugin) }
    fun cancelRemoval() { _state.value = _state.value.copy(pendingRemoval = null) }

    /** The user confirmed the pending removal. */
    suspend fun confirmPendingRemoval() {
        val plugin = _state.value.pendingRemoval ?: return
        _state.value = _state.value.copy(pendingRemoval = null)
        remove(plugin)
    }

    /** Removes a user install from the Profile shown when it was asked for. */
    suspend fun remove(plugin: HermesPlugin) {
        val profile = _state.value.profile ?: return
        val target = PluginsTarget(profile, plugin.key)
        if (_state.value.toggling.containsKey(target)) return
        _state.value = _state.value.copy(
            toggling = _state.value.toggling + (target to false),
            notice = null,
        )
        try {
            val clearedMemory = client.remove(plugin.key, profile)
            _state.value = _state.value.let { state ->
                state.copy(
                    toggling = state.toggling - target,
                    awaitingRestart = state.awaitingRestart - target,
                )
            }
            changeSerial += 1
            if (_state.value.profile != profile) return
            _state.value = _state.value.copy(
                notice = PluginsState.Notice.Reported(
                    if (clearedMemory) {
                        SettingText.key("%@ is removed from %@, which is back on its built-in memory.", plugin.name, profile)
                    } else {
                        SettingText.key("%@ is removed from %@.", plugin.name, profile)
                    },
                ),
            )
            read()
        } catch (refused: HostCallRefusal) {
            _state.value = _state.value.copy(toggling = _state.value.toggling - target)
            if (_state.value.profile == profile) {
                _state.value = _state.value.copy(notice = PluginsState.Notice.Refused(SettingText.raw(refused.message.orEmpty())))
            }
        } catch (_: Throwable) {
            _state.value = _state.value.copy(toggling = _state.value.toggling - target)
            if (_state.value.profile != profile) return
            _state.value = _state.value.copy(
                notice = PluginsState.Notice.Unconfirmed(
                    SettingText.key("The server didn't confirm removing %@. This list shows what it reports now.", plugin.name),
                ),
            )
            read()
        }
    }

    /**
     * Sends one toggle for the Profile shown when it was asked for. Its outcome reaches the screen
     * only while that Profile is still shown. Nothing here retries.
     */
    private suspend fun apply(plugin: HermesPlugin, turningOn: Boolean) {
        val profile = _state.value.profile ?: return
        val target = PluginsTarget(profile, plugin.key)
        if (_state.value.toggling.containsKey(target)) return
        _state.value = _state.value.copy(
            toggling = _state.value.toggling + (target to turningOn),
            notice = null,
        )
        try {
            val change = client.setPlugin(plugin.key, turningOn, profile)
            _state.value = _state.value.let { state ->
                val awaiting = when {
                    change.needsRestart -> state.awaitingRestart + target
                    !change.isUnchanged -> state.awaitingRestart - target
                    else -> state.awaitingRestart
                }
                state.copy(toggling = state.toggling - target, awaitingRestart = awaiting)
            }
            if (_state.value.profile != profile) return
            _state.value = _state.value.copy(
                notice = PluginsState.Notice.Reported(report(change, plugin.name, turningOn, profile)),
            )
            val row = change.plugin
            if (row != null) {
                changeSerial += 1
                replace(row)
            } else {
                read()
            }
        } catch (refused: HostCallRefusal) {
            _state.value = _state.value.copy(toggling = _state.value.toggling - target)
            if (_state.value.profile == profile) {
                _state.value = _state.value.copy(notice = PluginsState.Notice.Refused(SettingText.raw(refused.message.orEmpty())))
            }
        } catch (_: Throwable) {
            _state.value = _state.value.copy(toggling = _state.value.toggling - target)
            if (_state.value.profile != profile) return
            _state.value = _state.value.copy(
                notice = PluginsState.Notice.Unconfirmed(
                    SettingText.key("The server didn't confirm the change to %@. This list shows what it reports now.", plugin.name),
                ),
            )
            read()
        }
    }

    /** Asks the host to restart the shown Profile's gateway, after the user confirmed it. */
    suspend fun restartGateway() {
        val profile = _state.value.profile ?: return
        if (_state.value.isRestarting) return
        _state.value = _state.value.copy(isRestarting = true)
        try {
            client.restartGateway(profile)
            _state.value = _state.value.let { state ->
                state.copy(awaitingRestart = state.awaitingRestart.filter { it.profile != profile }.toSet())
            }
            if (_state.value.profile == profile) {
                _state.value = _state.value.copy(
                    notice = PluginsState.Notice.Reported(SettingText.key("The gateway for %@ is restarting.", profile)),
                )
            }
        } catch (error: Throwable) {
            if (_state.value.profile == profile) {
                _state.value = _state.value.copy(notice = PluginsState.Notice.Refused(messageFor(error)))
            }
        } finally {
            _state.value = _state.value.copy(isRestarting = false)
        }
    }

    /** Shows [name] with nothing carried over from the Profile before it. */
    private fun show(name: String) {
        _state.value = _state.value.copy(
            profile = name,
            status = PluginsState.Status.Loading,
            notice = null,
            pendingToggle = null,
            pendingRemoval = null,
            updateReview = null,
            setup = null,
            toggling = emptyMap(),
        )
        stakes = HermesPluginStakes()
    }

    private fun replace(row: HermesPlugin) {
        val current = _state.value
        val loaded = current.status as? PluginsState.Status.Loaded ?: return
        val index = loaded.plugins.indexOfFirst { it.key == row.key }
        if (index < 0) return
        val plugins = loaded.plugins.toMutableList()
        plugins[index] = row
        _state.value = current.copy(status = PluginsState.Status.Loaded(plugins))
    }

    /**
     * Lists the shown Profile's plugins, then reads what it relies on. Until that arrives every
     * plugin it might cover asks first, so a slow read never skips a warning.
     */
    private suspend fun read() {
        val profile = _state.value.profile ?: return
        val serial = ++readSerial
        val change = changeSerial
        val plugins = try {
            client.plugins(profile)
        } catch (error: Throwable) {
            if (serial != readSerial) return
            if (change != changeSerial) return read()
            _state.value = _state.value.copy(status = PluginsState.Status.Failed(messageFor(error)))
            return
        }
        if (serial != readSerial) return
        if (change != changeSerial) return read()
        _state.value = _state.value.copy(status = PluginsState.Status.Loaded(plugins))
        val stakes = client.stakes(profile)
        if (_state.value.profile == profile) this.stakes = stakes
    }

    private companion object {
        fun messageFor(error: Throwable): SettingText {
            val refusal = error as? HostCallRefusal
            if (refusal?.code == HermesConnectedAppsDeadEnd.ERROR_METHOD_NOT_FOUND) {
                return SettingText.key("This Hermes host can't manage plugins from Hermex. Update Hermes on the host, then try again.")
            }
            return SettingText.raw(error.message.orEmpty())
        }

        fun nameOf(source: HermesPluginSource): String = when (source) {
            is HermesPluginSource.Catalog -> source.name
            is HermesPluginSource.Repo -> source.identifier
        }

        fun appendFailedServers(text: SettingText, servers: List<String>): SettingText =
            servers.fold(text) { report, server ->
                SettingText.join(report, SettingText.key("MCP server %@ didn't connect.", server))
            }

        fun report(change: HermesPluginChange, name: String, profile: String): SettingText {
            if (change.isUnchanged) return SettingText.key("%@ is already up to date on %@.", name, profile)
            val report = when {
                change.needsRestart -> SettingText.key("%@ is updated on %@. It takes full effect after a restart.", name, profile)
                change.waitsForNextSession -> SettingText.key("%@ is updated on %@. New tools start in new sessions.", name, profile)
                else -> SettingText.key("%@ is updated on %@ and live now.", name, profile)
            }
            return appendFailedServers(report, change.failedServers)
        }

        fun report(install: HermesPluginInstall, profile: String): SettingText {
            val name = install.name
            val report = when {
                !install.isEnabled -> SettingText.key("%@ is installed on %@ and turned off.", name, profile)
                install.change.needsRestart -> SettingText.key("%@ is installed on %@. It takes full effect after a restart.", name, profile)
                install.change.waitsForNextSession -> SettingText.key("%@ is installed on %@. New tools start in new sessions.", name, profile)
                else -> SettingText.key("%@ is installed on %@ and live now.", name, profile)
            }
            return appendFailedServers(report, install.change.failedServers)
        }

        fun report(change: HermesPluginChange, name: String, turningOn: Boolean, profile: String): SettingText {
            if (change.isUnchanged) {
                return if (turningOn) {
                    SettingText.key("%@ was already on for %@.", name, profile)
                } else {
                    SettingText.key("%@ was already off for %@.", name, profile)
                }
            }
            val report = when {
                turningOn && change.needsRestart -> SettingText.key("%@ is on for %@. It takes full effect after a restart.", name, profile)
                turningOn && change.waitsForNextSession -> SettingText.key("%@ is on for %@. New tools start in new sessions.", name, profile)
                turningOn -> SettingText.key("%@ is on for %@ and live now.", name, profile)
                change.needsRestart -> SettingText.key("%@ is off for %@. It stops fully after a restart.", name, profile)
                else -> SettingText.key("%@ is off for %@.", name, profile)
            }
            return appendFailedServers(report, change.failedServers)
        }
    }
}
