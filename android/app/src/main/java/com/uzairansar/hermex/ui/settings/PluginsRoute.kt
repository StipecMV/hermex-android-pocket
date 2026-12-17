package com.uzairansar.hermex.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uzairansar.hermex.data.settings.HermesCatalogEntry
import com.uzairansar.hermex.data.settings.HermesPlugin
import com.uzairansar.hermex.data.settings.HermesPluginSetting
import com.uzairansar.hermex.data.settings.HermesPluginSource
import com.uzairansar.hermex.data.settings.PluginInstallInput
import com.uzairansar.hermex.data.settings.PluginsModel
import com.uzairansar.hermex.data.settings.PluginsState
import com.uzairansar.hermex.data.settings.SettingText
import com.uzairansar.hermex.ui.localization.localizedString
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

/**
 * The Plugins page (#1582), opened from a Hermes server's Settings page (iOS `PluginsView`,
 * `PluginsView.swift:7-324`): one Profile's plugins with search and filters, each row's switch
 * applying at once unless Hermex or sign-in relies on it. **+** installs after a review, and a
 * user install removes, or opens its own page for the two plugins Hermex manages itself.
 */
@Composable
fun PluginsRoute(
    model: PluginsModel,
    onBack: () -> Unit,
    onOpenScreen: (String) -> Unit = {},
    onOpenNotifications: () -> Unit = {},
) {
    val state by model.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var showProfilePicker by rememberSaveable { mutableStateOf(false) }
    var detailKey by rememberSaveable { mutableStateOf<String?>(null) }
    var catalogEntryDetail by remember { mutableStateOf<HermesCatalogEntry?>(null) }
    var installOpen by rememberSaveable { mutableStateOf(false) }
    var installEntryName by rememberSaveable { mutableStateOf<String?>(null) }
    var showRestartDialog by rememberSaveable { mutableStateOf(false) }
    val profile = state.profile

    LaunchedEffect(model) { model.load() }
    LaunchedEffect(state.tab, state.status, state.catalog) {
        val wantsCatalog = state.tab == PluginsState.Tab.Discover ||
            (state.status is PluginsState.Status.Loaded && state.plugins.any { !it.isBundled })
        if (wantsCatalog && state.catalog is PluginsState.CatalogState.Idle) {
            model.loadCatalog()
        }
    }

    val installEntry = installEntryName?.let { entryName ->
        (state.catalog as? PluginsState.CatalogState.Loaded)?.catalog?.entries?.get(entryName)
            ?: model.catalogEntry(entryName)
    }

    if (detailKey != null && profile != null) {
        PluginDetailPage(
            pluginKey = detailKey!!,
            model = model,
            profile = profile,
            onBack = { detailKey = null },
            onOpenScreen = onOpenScreen,
            onOpenNotifications = onOpenNotifications,
        )
        return
    }

    if (catalogEntryDetail != null && profile != null) {
        val entry = catalogEntryDetail!!
        PluginCatalogDetailPage(
            entry = entry,
            model = model,
            profile = profile,
            onBack = { catalogEntryDetail = null },
            onReview = {
                installEntryName = entry.name
                catalogEntryDetail = null
                installOpen = true
            },
        )
        return
    }

    HostPage(
        title = "Plugins",
        onBack = onBack,
        trailing = {
            TextButton(
                onClick = {
                    installEntryName = null
                    installOpen = true
                },
                enabled = profile != null,
            ) {
                Text(localizedString("Install Plugin"))
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            if (profile != null) {
                HostCard {
                    if (state.profiles.size > 1) {
                        HostClickableRow(onClick = { showProfilePicker = true }) {
                            Text(
                                localizedString("Profile"),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                profile,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    } else {
                        HostLabeledRow(label = "Profile", value = profile)
                    }
                }
            }

            if (state.notice != null) {
                HostCard {
                    NoticeRow(state.notice!!)
                    if (state.needsRestart) {
                        TextButton(
                            onClick = { showRestartDialog = true },
                            enabled = !state.isRestarting,
                        ) {
                            Text(localizedString("Restart Gateway…"))
                        }
                    }
                }
            } else if (state.needsRestart) {
                HostCard {
                    TextButton(
                        onClick = { showRestartDialog = true },
                        enabled = !state.isRestarting,
                    ) {
                        Text(localizedString("Restart Gateway…"))
                    }
                }
            }

            state.setup?.let { setup ->
                PluginSetupSection(setup = setup, model = model)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HostChip(
                    title = localizedString("Installed"),
                    selected = state.tab == PluginsState.Tab.Installed,
                    onClick = { model.selectTab(PluginsState.Tab.Installed) },
                )
                HostChip(
                    title = localizedString("Discover"),
                    selected = state.tab == PluginsState.Tab.Discover,
                    onClick = { model.selectTab(PluginsState.Tab.Discover) },
                )
            }
            HostSearchField(
                value = state.query,
                onValueChange = model::query,
                placeholder = if (state.tab == PluginsState.Tab.Installed) "Search installed" else "Search plugins",
            )

            if (state.tab == PluginsState.Tab.Installed) {
                InstalledPluginsContent(
                    state = state,
                    model = model,
                    scope = scope,
                    onOpenDetail = { detailKey = it },
                    onOpenScreen = onOpenScreen,
                    onOpenNotifications = onOpenNotifications,
                )
            } else {
                DiscoverPluginsContent(
                    state = state,
                    model = model,
                    scope = scope,
                    onOpenEntry = { catalogEntryDetail = it },
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (installOpen && profile != null) {
        PluginInstallDialog(
            model = model,
            profile = profile,
            entry = installEntry,
            onDismiss = {
                installOpen = false
                installEntryName = null
            },
        )
    }

    state.updateReview?.let { review ->
        PluginUpdateReviewDialog(
            review = review,
            model = model,
            scope = scope,
        )
    }

    state.pendingToggle?.let { pending ->
        AlertDialog(
            onDismissRequest = { model.cancelPendingToggle() },
            title = {
                Text(
                    if (pending.turningOn) {
                        localizedString("Turn on %@?", pending.plugin.name)
                    } else {
                        localizedString("Turn off %@?", pending.plugin.name)
                    },
                )
            },
            text = { Text(pending.warning.resolved()) },
            confirmButton = {
                TextButton(onClick = { scope.launch { model.confirmPendingToggle() } }) {
                    Text(if (pending.turningOn) localizedString("Turn On") else localizedString("Turn Off"))
                }
            },
            dismissButton = {
                TextButton(onClick = { model.cancelPendingToggle() }) {
                    Text(if (pending.turningOn) localizedString("Keep Off") else localizedString("Keep On"))
                }
            },
        )
    }

    state.pendingRemoval?.let { plugin ->
        AlertDialog(
            onDismissRequest = { model.cancelRemoval() },
            title = { Text(localizedString("Remove %@ from %@?", plugin.name, profile.orEmpty())) },
            text = {
                Text(localizedString("This deletes its files from %@ on the host. You can install it again later.", profile.orEmpty()))
            },
            confirmButton = {
                TextButton(onClick = { scope.launch { model.confirmPendingRemoval() } }) {
                    Text(localizedString("Remove"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { model.cancelRemoval() }) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }

    if (showRestartDialog) {
        AlertDialog(
            onDismissRequest = { showRestartDialog = false },
            title = { Text(localizedString("Restart the gateway?")) },
            text = {
                Text(
                    localizedString(
                        "Running work on %@ stops. If this host runs one gateway for all its Profiles, work on the others stops too.",
                        profile.orEmpty(),
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRestartDialog = false
                        scope.launch { model.restartGateway() }
                    },
                ) {
                    Text(localizedString("Restart"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestartDialog = false }) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }

    if (showProfilePicker && profile != null) {
        AlertDialog(
            onDismissRequest = { showProfilePicker = false },
            title = { Text(localizedString("Profile")) },
            text = {
                Column {
                    state.profiles.forEach { name ->
                        HostClickableRow(
                            onClick = {
                                showProfilePicker = false
                                scope.launch { model.select(name) }
                            },
                        ) {
                            Text(
                                name,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (name == profile) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showProfilePicker = false }) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }
}

@Composable
private fun NoticeRow(notice: PluginsState.Notice) {
    val (text, color) = when (notice) {
        is PluginsState.Notice.Reported -> notice.text to MaterialTheme.colorScheme.primary
        is PluginsState.Notice.Refused -> notice.text to MaterialTheme.colorScheme.error
        is PluginsState.Notice.Unconfirmed -> notice.text to MaterialTheme.colorScheme.tertiary
    }
    Text(
        text.resolved(),
        style = MaterialTheme.typography.bodySmall,
        color = color,
    )
}

@Composable
private fun InstalledPluginsContent(
    state: PluginsState,
    model: PluginsModel,
    scope: kotlinx.coroutines.CoroutineScope,
    onOpenDetail: (String) -> Unit,
    onOpenScreen: (String) -> Unit,
    onOpenNotifications: () -> Unit,
) {
    when (val status = state.status) {
        PluginsState.Status.Loading -> HostEmptyState(title = "Loading plugins…")
        is PluginsState.Status.Failed -> HostEmptyState(
            title = "Couldn't Load Plugins",
            message = status.message.resolved(),
            actionLabel = "Try Again",
            onAction = { scope.launch { model.load() } },
        )
        is PluginsState.Status.Loaded -> {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PluginsState.Filter.entries.forEach { filter ->
                    HostChip(
                        title = localizedString(filter.titleKey) + " " + state.count(filter),
                        selected = state.filter == filter,
                        onClick = { model.filter(filter) },
                    )
                }
            }
            val groups = state.groups
            if (groups.isEmpty()) {
                HostEmptyState(title = "No Plugins Match")
            }
            groups.forEach { group ->
                HostSectionTitle(group.kind.titleKey)
                HostCard {
                    group.plugins.forEachIndexed { index, plugin ->
                        PluginRow(
                            plugin = plugin,
                            state = state,
                            model = model,
                            scope = scope,
                            onOpenDetail = { onOpenDetail(plugin.key) },
                            onOpenScreen = onOpenScreen,
                            onOpenNotifications = onOpenNotifications,
                        )
                        if (index != group.plugins.lastIndex) HostDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginRow(
    plugin: HermesPlugin,
    state: PluginsState,
    model: PluginsModel,
    scope: kotlinx.coroutines.CoroutineScope,
    onOpenDetail: () -> Unit,
    onOpenScreen: (String) -> Unit,
    onOpenNotifications: () -> Unit,
) {
    val isBusy = state.isToggling(plugin)
    val details = if (isBusy) {
        localizedString("Applying…")
    } else {
        listOfNotNull(plugin.category, plugin.version, plugin.origin).filter { it.isNotEmpty() }.joinToString(" · ")
    }
    val removalReason = state.removalReason(plugin)
    val profile = state.profile
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    plugin.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (plugin.summary.isNotEmpty()) {
                    Text(
                        plugin.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    details,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (removalReason != null) {
                    Text(
                        if (removalReason.isEmpty()) {
                            localizedString("Removed from the catalog.")
                        } else {
                            localizedString("Removed from the catalog: %@", removalReason)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
            if (plugin.hasUpdate) {
                TextButton(
                    onClick = { scope.launch { model.update(plugin) } },
                    enabled = !isBusy,
                ) {
                    Text(localizedString("Update"))
                }
            }
            Switch(
                checked = state.isOn(plugin),
                onCheckedChange = { turningOn -> scope.launch { model.requestToggle(plugin, turningOn) } },
                enabled = !isBusy,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onOpenDetail) {
                Text(localizedString("Details"))
            }
            if (plugin.key == "hermex-push") {
                TextButton(onClick = onOpenNotifications) {
                    Text(localizedString("Manage"))
                }
            } else if (plugin.key == "hermex-screen" && plugin.isEnabled) {
                TextButton(onClick = { if (profile != null) onOpenScreen(profile) }) {
                    Text(localizedString("Manage"))
                }
            } else if (!plugin.isBundled) {
                TextButton(
                    onClick = { model.requestRemoval(plugin) },
                    enabled = !isBusy,
                ) {
                    Text(localizedString("Remove"), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun DiscoverPluginsContent(
    state: PluginsState,
    model: PluginsModel,
    scope: kotlinx.coroutines.CoroutineScope,
    onOpenEntry: (HermesCatalogEntry) -> Unit,
) {
    when (val catalog = state.catalog) {
        PluginsState.CatalogState.Idle, PluginsState.CatalogState.Loading ->
            HostEmptyState(title = "Loading the catalog…")
        is PluginsState.CatalogState.Failed -> HostEmptyState(
            title = "Couldn't Load the Catalog",
            message = catalog.message.resolved(),
            actionLabel = "Try Again",
            onAction = { scope.launch { model.loadCatalog() } },
        )
        is PluginsState.CatalogState.Loaded -> {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                HostChip(
                    title = localizedString("All"),
                    selected = state.discoverCategory == null,
                    onClick = { model.discoverCategory(null) },
                )
                state.discoverCategories.forEach { category ->
                    HostChip(
                        title = discoverCategoryTitle(category),
                        selected = state.discoverCategory == category,
                        onClick = { model.discoverCategory(category) },
                    )
                }
            }
            val groups = state.discoverGroups
            if (groups.isEmpty()) {
                HostEmptyState(title = "No Plugins Match")
            }
            val installed = state.installedCatalogNames
            groups.forEach { group ->
                HostSectionTitle("${tierTitle(group.tier)} · ${group.entries.size}")
                HostCard {
                    group.entries.forEachIndexed { index, entry ->
                        CatalogEntryRow(
                            entry = entry,
                            model = model,
                            isInstalled = installed?.contains(entry.name),
                            onOpen = { onOpenEntry(entry) },
                            onGet = { onOpenEntry(entry) },
                        )
                        if (index != group.entries.lastIndex) HostDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogEntryRow(
    entry: HermesCatalogEntry,
    model: PluginsModel,
    isInstalled: Boolean?,
    onOpen: () -> Unit,
    onGet: () -> Unit,
) {
    val isTooNew = model.isTooNew(entry)
    val details = buildList {
        if (entry.maintainer.isNotEmpty()) add(entry.maintainer)
        if (entry.needsDesktop) add(localizedString("Needs Hermes Desktop"))
        if (isTooNew) add(localizedString("Needs Hermes %@", entry.minimumHermes))
    }.joinToString(" · ")
    HostClickableRow(onClick = onOpen) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                entry.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.summary.isNotEmpty()) {
                Text(
                    entry.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (details.isNotEmpty()) {
                Text(
                    details,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        when {
            isInstalled == true -> Text(
                localizedString("Installed"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
            isInstalled == false && !isTooNew -> TextButton(onClick = onGet) {
                Text(localizedString("Get"))
            }
        }
    }
}

@Composable
private fun discoverCategoryTitle(category: String): String {
    val key = when (category) {
        "tools" -> "Tools"
        "memory" -> "Memory"
        "web" -> "Web"
        "models" -> "Models"
        "voice" -> "Voice"
        "automation" -> "Automation"
        "platform" -> "Platforms"
        "general" -> "General"
        "desktop" -> "Desktop"
        else -> null
    }
    return if (key != null) localizedString(key) else category.replaceFirstChar { it.uppercase() }
}

@Composable
private fun tierTitle(tier: HermesCatalogEntry.Tier): String = when (tier) {
    HermesCatalogEntry.Tier.Official -> localizedString("Official")
    HermesCatalogEntry.Tier.Verified -> localizedString("Verified")
    HermesCatalogEntry.Tier.Community -> localizedString("Community")
}

@Composable
private fun tierWarning(tier: HermesCatalogEntry.Tier): String = when (tier) {
    HermesCatalogEntry.Tier.Official -> localizedString("Nous maintains this plugin. It still runs on your host with the same access as Hermes.")
    HermesCatalogEntry.Tier.Verified -> localizedString("Nous verified this comes from the company whose product it integrates. It still runs on your host with the same access as Hermes.")
    HermesCatalogEntry.Tier.Community -> localizedString("Nous reviewed this listing at this commit. It still runs on your host with the same access as Hermes. Install only what you trust.")
}

@Composable
private fun PluginCatalogReviewFacts(
    entry: HermesCatalogEntry,
    model: PluginsModel,
    profile: String?,
) {
    val isTooNew = model.isTooNew(entry)
    HostCard {
        Text(
            entry.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            listOf(tierTitle(entry.tier), entry.maintainer, entry.version).filter { it.isNotEmpty() }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
        if (isTooNew) {
            Text(
                localizedString("This plugin needs Hermes %@ or later, so this host can't install it yet.", entry.minimumHermes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (profile != null) {
            Text(
                tierWarning(entry.tier),
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.tier == HermesCatalogEntry.Tier.Community) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary,
            )
            HostLabeledRow(label = "Installs to", value = profile)
        }
        HostLabeledRow(label = "Source", value = entry.source)
        HostLabeledRow(label = "Commit", value = entry.commit, monospace = true)
        if (entry.requiredKeys.isNotEmpty()) {
            HostLabeledRow(label = "Needs key", value = entry.requiredKeys.joinToString(", "), monospace = true)
        }
        if (entry.needsDesktop) {
            HostLabeledRow(label = "Needs", value = localizedString("Hermes Desktop"))
        }
        if (entry.platforms.isNotEmpty()) {
            HostLabeledRow(label = "Runs on", value = entry.platforms.joinToString(", "))
        }
    }
    if (entry.summary.isNotEmpty()) {
        HostSectionTitle("About")
        HostCard { Text(entry.summary, style = MaterialTheme.typography.bodySmall) }
    }
    entry.disclosure?.let { disclosure ->
        HostSectionTitle("Disclosure")
        HostCard { Text(disclosure, style = MaterialTheme.typography.bodySmall) }
    }
    if (entry.knownIssues.isNotEmpty()) {
        HostSectionTitle("Known Issues")
        HostCard {
            entry.knownIssues.forEach { issue ->
                Text(issue, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun PluginCatalogDetailPage(
    entry: HermesCatalogEntry,
    model: PluginsModel,
    profile: String,
    onBack: () -> Unit,
    onReview: () -> Unit,
) {
    val installed = model.installedNamesOrNull()?.contains(entry.name)
    val tooNew = model.isTooNew(entry)
    HostPage(title = entry.title, onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            PluginCatalogReviewFacts(entry = entry, model = model, profile = null)
            Spacer(Modifier.height(8.dp))
            TextButton(
                onClick = onReview,
                enabled = installed == false && !tooNew,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (installed == true) {
                        localizedString("Installed on %@", profile)
                    } else {
                        localizedString("Review and Install")
                    },
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun PluginSetupSection(
    setup: PluginsState.PluginSetup,
    model: PluginsModel,
) {
    val scope = rememberCoroutineScope()
    HostSectionTitle("Finish Setup")
    HostCard {
        setup.keys.forEachIndexed { index, keyName ->
            SetupKeyRow(name = keyName, model = model, scope = scope)
            if (index != setup.keys.lastIndex) HostDivider()
        }
        TextButton(onClick = { model.dismissSetup() }) {
            Text(localizedString("Not Now"))
        }
    }
    HostFootnoteRaw(localizedString("%@ needs these on %@ before it can run.", setup.name, setup.profile))
}

@Composable
private fun SetupKeyRow(
    name: String,
    model: PluginsModel,
    scope: kotlinx.coroutines.CoroutineScope,
) {
    var value by remember(name) { mutableStateOf("") }
    var isSaving by remember(name) { mutableStateOf(false) }
    var failure by remember(name) { mutableStateOf<String?>(null) }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            name,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        )
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(localizedString("Paste the key")) },
            visualTransformation = PasswordVisualTransformation(),
            enabled = !isSaving,
        )
        failure?.let { message ->
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        TextButton(
            onClick = {
                isSaving = true
                failure = null
                scope.launch {
                    try {
                        model.saveKey(name, value)
                        value = ""
                    } catch (error: Throwable) {
                        failure = error.message.orEmpty()
                    }
                    isSaving = false
                }
            },
            enabled = value.isNotEmpty() && !isSaving,
        ) {
            Text(localizedString("Save Key"))
        }
    }
}

@Composable
private fun PluginInstallDialog(
    model: PluginsModel,
    profile: String,
    entry: HermesCatalogEntry?,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var input by remember(entry) { mutableStateOf(entry?.name.orEmpty()) }
    var enablesAfterInstall by remember(entry) { mutableStateOf(true) }
    var isInstalling by remember(entry) { mutableStateOf(false) }
    var refusal by remember(entry) { mutableStateOf<String?>(null) }
    var canReplace by remember(entry) { mutableStateOf(false) }
    var isConfirmingReplace by remember(entry) { mutableStateOf(false) }

    val parsed = PluginInstallInput.parse(input)
    val review = model.review(parsed)
    val source: HermesPluginSource? = when (review) {
        is PluginsState.InstallReview.Repo -> HermesPluginSource.Repo(review.identifier)
        is PluginsState.InstallReview.Catalog -> if (model.isTooNew(review.entry)) {
            null
        } else {
            HermesPluginSource.Catalog(review.entry.name, review.entry.pin)
        }
        else -> null
    }

    LaunchedEffect(parsed) {
        if (parsed is PluginInstallInput.CatalogName) model.loadCatalog()
    }

    fun install(replace: Boolean) {
        val chosen = source ?: return
        if (isInstalling) return
        isInstalling = true
        refusal = null
        scope.launch {
            val result = model.install(chosen, profile, replace, enablesAfterInstall)
            isInstalling = false
            when (result) {
                PluginsState.InstallResult.Finished -> onDismiss()
                is PluginsState.InstallResult.AlreadyExists -> {
                    refusal = result.message
                    canReplace = true
                }
                is PluginsState.InstallResult.Refused -> {
                    refusal = result.message
                    canReplace = false
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isInstalling) onDismiss() },
        title = {
            Text(if (entry == null) localizedString("Install Plugin") else localizedString("Review Install"))
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (entry == null) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { newValue ->
                            input = newValue
                            refusal = null
                            canReplace = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(localizedString("Repository or URL")) },
                        placeholder = { Text(localizedString("owner/repository")) },
                        singleLine = true,
                        enabled = !isInstalling,
                    )
                    Text(
                        when (review) {
                            PluginsState.InstallReview.Invalid ->
                                localizedString("Hermex can't read that as a repository or a plugin name.")
                            is PluginsState.InstallReview.NotInCatalog ->
                                localizedString(
                                    "The catalog has no plugin named %@. Enter owner/repository to install from a repository.",
                                    review.name,
                                )
                            is PluginsState.InstallReview.CatalogUnavailable -> review.message.resolved()
                            else -> localizedString("Also takes a catalog name, hermes plugins install name, or a hermes://plugin/install link.")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                refusal?.let { message ->
                    Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    if (canReplace) {
                        TextButton(
                            onClick = { isConfirmingReplace = true },
                            enabled = !isInstalling,
                        ) {
                            Text(localizedString("Replace…"), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                when (review) {
                    is PluginsState.InstallReview.Repo -> {
                        Text(
                            localizedString("Nobody reviewed this. Hermes will download this code and run it on your host, with the same access as Hermes. It installs the latest commit, not a pinned one."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        HostLabeledRow(label = "Installs to", value = profile)
                        HostLabeledRow(label = "Source", value = review.identifier)
                    }
                    is PluginsState.InstallReview.Catalog -> PluginCatalogReviewFacts(
                        entry = review.entry,
                        model = model,
                        profile = profile,
                    )
                    is PluginsState.InstallReview.Removed -> {
                        Text(
                            if (review.reason.isEmpty()) {
                                localizedString("Nous removed %@ from the catalog, so it can't be installed.", review.name)
                            } else {
                                localizedString("Nous removed %@ from the catalog, so it can't be installed: %@", review.name, review.reason)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    PluginsState.InstallReview.LoadingCatalog -> {
                        Text(
                            localizedString("Looking in the catalog…"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    else -> Unit
                }
                if (source != null) {
                    HostClickableRow(onClick = { enablesAfterInstall = !enablesAfterInstall }) {
                        Text(
                            localizedString("Enable after install"),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Switch(
                            checked = enablesAfterInstall,
                            onCheckedChange = { enablesAfterInstall = it },
                            enabled = !isInstalling,
                        )
                    }
                    Text(
                        localizedString("Makes it available to new sessions on %@.", profile),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                if (isInstalling) {
                    Text(
                        localizedString("The host is downloading it, which can take a few minutes."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { install(replace = false) },
                enabled = source != null && !isInstalling,
            ) {
                Text(
                    if (isInstalling) {
                        localizedString("Installing…")
                    } else {
                        localizedString("Install on %@", profile)
                    },
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isInstalling,
            ) {
                Text(localizedString("Cancel"))
            }
        },
    )

    if (isConfirmingReplace) {
        val repoSource = source is HermesPluginSource.Repo
        AlertDialog(
            onDismissRequest = { isConfirmingReplace = false },
            title = { Text(localizedString("Replace the copy on %@?", profile)) },
            text = {
                Text(
                    if (repoSource) {
                        localizedString("This overwrites the installed plugin. Replacing also lets through anything Hermes's security scan marks as caution, without showing it to you. A dangerous result is still blocked.")
                    } else {
                        localizedString("This overwrites the installed plugin with the commit shown here.")
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        isConfirmingReplace = false
                        install(replace = true)
                    },
                ) {
                    Text(localizedString("Replace"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { isConfirmingReplace = false }) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }
}

@Composable
internal fun PluginDetailPage(
    pluginKey: String,
    model: PluginsModel,
    profile: String,
    onBack: () -> Unit,
    onOpenScreen: (String) -> Unit,
    onOpenNotifications: () -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val plugin = state.plugins.firstOrNull { it.key == pluginKey }
    val scope = rememberCoroutineScope()
    var isSavingSettings by remember { mutableStateOf(false) }
    var settingsRefusal by remember { mutableStateOf<SettingText?>(null) }

    HostPage(title = plugin?.name.orEmpty(), onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            state.notice?.let { notice ->
                HostCard { NoticeRow(notice) }
            }
            if (plugin == null) {
                HostEmptyState(title = "This Plugin Is Gone")
                return@Column
            }
            HostCard {
                Text(plugin.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (plugin.summary.isNotEmpty()) {
                    Text(
                        plugin.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                HostLabeledRow(label = "Key", value = plugin.key)
                if (plugin.version.isNotEmpty()) HostLabeledRow(label = "Version", value = plugin.version)
                if (plugin.hasUpdate && plugin.updateVersion != null) {
                    HostLabeledRow(label = "Update available", value = plugin.updateVersion)
                }
                HostLabeledRow(label = "Source", value = plugin.origin)
                HostDivider()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (plugin.key == "hermex-push") {
                        TextButton(onClick = onOpenNotifications) { Text(localizedString("Manage")) }
                    } else if (plugin.key == "hermex-screen" && plugin.isEnabled) {
                        TextButton(onClick = { onOpenScreen(profile) }) { Text(localizedString("Manage")) }
                    } else if (!plugin.isBundled) {
                        TextButton(onClick = { model.requestRemoval(plugin) }) {
                            Text(localizedString("Remove"), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            if (plugin.settings.isNotEmpty()) {
                PluginSettingsForm(
                    plugin = plugin,
                    model = model,
                    scope = scope,
                    isSaving = isSavingSettings,
                    refusal = settingsRefusal,
                    onSavingChange = { isSavingSettings = it },
                    onRefusalChange = { settingsRefusal = it },
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    state.pendingRemoval?.let { pending ->
        AlertDialog(
            onDismissRequest = { model.cancelRemoval() },
            title = { Text(localizedString("Remove %@ from %@?", pending.name, state.profile.orEmpty())) },
            text = {
                Text(localizedString("This deletes its files from %@ on the host. You can install it again later.", state.profile.orEmpty()))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            model.confirmPendingRemoval()
                            onBack()
                        }
                    },
                ) {
                    Text(localizedString("Remove"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { model.cancelRemoval() }) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }
}

@Composable
private fun PluginSettingsForm(
    plugin: HermesPlugin,
    model: PluginsModel,
    scope: kotlinx.coroutines.CoroutineScope,
    isSaving: Boolean,
    refusal: SettingText?,
    onSavingChange: (Boolean) -> Unit,
    onRefusalChange: (SettingText?) -> Unit,
) {
    val drafts = remember(plugin.key) {
        mutableStateMapOf<String, String>().apply {
            plugin.settings.forEach { field -> put(field.key, field.text) }
        }
    }
    var previousSettings by remember(plugin.key) { mutableStateOf(plugin.settings) }
    var choiceField by remember { mutableStateOf<HermesPluginSetting?>(null) }
    LaunchedEffect(plugin.settings) {
        val old = previousSettings
        plugin.settings.forEach { field ->
            val previousText = old.firstOrNull { it.key == field.key }?.text
            if (drafts[field.key] == null || drafts[field.key] == previousText) {
                drafts[field.key] = field.text
            }
        }
        previousSettings = plugin.settings
    }

    val problems = plugin.settings.mapNotNull { field ->
        val parsed = field.parse(drafts[field.key] ?: "")
        if (parsed is HermesPluginSetting.Parsed.Invalid) field.key to parsed.messageKey else null
    }.toMap()
    val changes: Map<String, JsonElement> = plugin.settings.mapNotNull { field ->
        val parsed = field.parse(drafts[field.key] ?: "")
        if (parsed is HermesPluginSetting.Parsed.Value && parsed.value != field.value) {
            field.key to parsed.value
        } else {
            null
        }
    }.toMap()
    val hasNonSecret = plugin.settings.any { it.kind !is HermesPluginSetting.Kind.Secret }

    HostSectionTitle("Settings")
    HostCard {
        plugin.settings.forEachIndexed { index, field ->
            val label = if (field.isRequired) {
                localizedString("%@ (required)", field.label)
            } else {
                field.label
            }
            when (val kind = field.kind) {
                is HermesPluginSetting.Kind.Secret -> {
                    PluginSecretField(
                        label = label,
                        env = kind.env,
                        isSet = kind.isSet,
                        plugin = plugin,
                        model = model,
                        scope = scope,
                    )
                }
                HermesPluginSetting.Kind.BooleanKind -> {
                    HostClickableRow(onClick = {
                        val next = if (drafts[field.key] == "true") "false" else "true"
                        drafts[field.key] = next
                        onRefusalChange(null)
                    }) {
                        Text(
                            label,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Switch(
                            checked = drafts[field.key] == "true",
                            onCheckedChange = { checked ->
                                drafts[field.key] = if (checked) "true" else "false"
                                onRefusalChange(null)
                            },
                        )
                    }
                }
                is HermesPluginSetting.Kind.Choice -> {
                    HostClickableRow(onClick = { choiceField = field }) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                drafts[field.key].orEmpty().ifEmpty { localizedString("Not set") },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
                else -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedTextField(
                            value = drafts[field.key] ?: "",
                            onValueChange = { newValue ->
                                drafts[field.key] = newValue
                                onRefusalChange(null)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(label) },
                            singleLine = kind != HermesPluginSetting.Kind.JsonKind,
                            minLines = if (kind == HermesPluginSetting.Kind.JsonKind) 3 else 1,
                            keyboardOptions = if (kind == HermesPluginSetting.Kind.Number) {
                                KeyboardOptions(keyboardType = KeyboardType.Number)
                            } else {
                                KeyboardOptions.Default
                            },
                            textStyle = if (kind == HermesPluginSetting.Kind.JsonKind) {
                                MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                            } else {
                                MaterialTheme.typography.bodyMedium
                            },
                        )
                    }
                }
            }
            if (field.description.isNotEmpty()) {
                Text(
                    field.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            problems[field.key]?.let { problemKey ->
                Text(
                    localizedString(problemKey),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (index != plugin.settings.lastIndex) HostDivider()
        }
        if (hasNonSecret) {
            refusal?.let { message ->
                Text(
                    message.resolved(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            TextButton(
                onClick = {
                    onSavingChange(true)
                    scope.launch {
                        val refusalResult = model.saveSettings(plugin, changes)
                        onRefusalChange(refusalResult)
                        onSavingChange(false)
                    }
                },
                enabled = changes.isNotEmpty() && problems.isEmpty() && !isSaving,
            ) {
                Text(
                    if (isSaving) localizedString("Saving…") else localizedString("Save Settings"),
                )
            }
        }
    }

    choiceField?.let { field ->
        val choices = (field.kind as? HermesPluginSetting.Kind.Choice)?.choices.orEmpty()
        AlertDialog(
            onDismissRequest = { choiceField = null },
            title = { Text(field.label) },
            text = {
                Column {
                    HostClickableRow(onClick = {
                        drafts[field.key] = ""
                        choiceField = null
                        onRefusalChange(null)
                    }) {
                        Text(localizedString("Not set"), style = MaterialTheme.typography.bodyMedium)
                    }
                    choices.forEach { choice ->
                        HostClickableRow(onClick = {
                            drafts[field.key] = choice
                            choiceField = null
                            onRefusalChange(null)
                        }) {
                            Text(choice, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { choiceField = null }) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }
}

@Composable
private fun PluginSecretField(
    label: String,
    env: String,
    isSet: Boolean,
    plugin: HermesPlugin,
    model: PluginsModel,
    scope: kotlinx.coroutines.CoroutineScope,
) {
    var value by remember(env) { mutableStateOf("") }
    var isSaving by remember(env) { mutableStateOf(false) }
    var failure by remember(env) { mutableStateOf<String?>(null) }
    var isConfirmingRemove by remember(env) { mutableStateOf(false) }

    fun save(newValue: String?) {
        if (isSaving) return
        isSaving = true
        failure = null
        scope.launch {
            try {
                model.setSecret(env, newValue, plugin)
                value = ""
            } catch (error: Throwable) {
                failure = error.message.orEmpty()
            }
            isSaving = false
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(
                if (isSet) localizedString("Set") else localizedString("Not set"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        Text(
            env,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.secondary,
        )
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(if (isSet) localizedString("Replace the key") else localizedString("Paste the key")) },
            visualTransformation = PasswordVisualTransformation(),
            enabled = !isSaving,
        )
        failure?.let { message ->
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                onClick = { save(value) },
                enabled = value.isNotEmpty() && !isSaving,
            ) {
                Text(localizedString("Save Key"))
            }
            if (isSet) {
                TextButton(
                    onClick = { isConfirmingRemove = true },
                    enabled = !isSaving,
                ) {
                    Text(localizedString("Remove Key"), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (isConfirmingRemove) {
        AlertDialog(
            onDismissRequest = { isConfirmingRemove = false },
            title = { Text(localizedString("Remove %@?", env)) },
            text = {
                Text(localizedString("This deletes it from this Profile's .env on the host, and the plugin can't use it until you add it again."))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        isConfirmingRemove = false
                        save(null)
                    },
                ) {
                    Text(localizedString("Remove"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { isConfirmingRemove = false }) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }
}

@Composable
private fun PluginUpdateReviewDialog(
    review: PluginsState.UpdateReview,
    model: PluginsModel,
    scope: kotlinx.coroutines.CoroutineScope,
) {
    val acceptTitle: String? = when (val reason = review.reason) {
        is PluginsState.UpdateReview.Reason.NewAbilities -> localizedString("Accept and Update")
        is PluginsState.UpdateReview.Reason.Scan -> if (reason.canOverride) {
            localizedString("Update Anyway")
        } else {
            null
        }
    }
    AlertDialog(
        onDismissRequest = {
            if (acceptTitle == null) model.dismissUpdateReview()
        },
        title = { Text(localizedString("Review Update")) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    review.plugin.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                when (val reason = review.reason) {
                    is PluginsState.UpdateReview.Reason.NewAbilities -> {
                        Text(
                            localizedString("This update gives the plugin new abilities. Nothing changes until you accept."),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        reason.abilities.forEach { ability ->
                            Text(ability, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    is PluginsState.UpdateReview.Reason.Scan -> {
                        Text(
                            if (reason.canOverride) {
                                localizedString("Hermes's security scan flagged this update. Nothing changes unless you update anyway.")
                            } else {
                                localizedString("Hermes's security scan found this update dangerous, so it can't be applied.")
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (reason.findings.isNotEmpty()) {
                            Text(
                                localizedString("Findings"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            reason.findings.forEach { finding ->
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(finding.description, style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        listOf(finding.severity, finding.location).filter { it.isNotEmpty() }.joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (acceptTitle != null) {
                TextButton(onClick = { scope.launch { model.accept(review) } }) {
                    Text(acceptTitle)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { model.dismissUpdateReview() }) {
                Text(if (acceptTitle == null) localizedString("Close") else localizedString("Cancel"))
            }
        },
    )
}
