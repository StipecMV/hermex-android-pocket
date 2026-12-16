package com.uzairansar.hermex.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uzairansar.hermex.data.settings.APIKeysModel
import com.uzairansar.hermex.data.settings.APIKeysState
import com.uzairansar.hermex.data.settings.HermesEnvKey
import com.uzairansar.hermex.ui.localization.localizedString
import kotlinx.coroutines.launch

/** The custom key field's iOS placeholder (`Text(verbatim: "MY_API_KEY")`, not localized copy). */
private const val CustomKeyPlaceholder = "MY_API_KEY"

/**
 * The API Keys page (#1318), opened from a Hermes server's Settings page (iOS `APIKeysView`,
 * `APIKeysView.swift:5-138`): the keys one Profile's `.env` sets, by category, each opening to be
 * replaced or removed, and **+** to add another.
 */
@Composable
fun APIKeysRoute(
    model: APIKeysModel,
    onBack: () -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    var formOpen by rememberSaveable { mutableStateOf(false) }
    var formKeyName by rememberSaveable { mutableStateOf<String?>(null) }
    var showProfilePicker by rememberSaveable { mutableStateOf(false) }
    val profile = state.profile

    LaunchedEffect(model) { model.load() }

    if (formOpen && profile != null) {
        val key = state.keys.firstOrNull { it.name == formKeyName }
        APIKeyFormPage(
            key = key,
            profile = profile,
            model = model,
            onBack = { formOpen = false },
            onDone = {
                formOpen = false
                pickerOpen = false
            },
        )
        return
    }

    if (pickerOpen && profile != null) {
        APIKeyPickerPage(
            keys = state.keys,
            profile = profile,
            onBack = { pickerOpen = false },
            onPick = { keyOrNull ->
                formKeyName = keyOrNull?.name
                formOpen = true
            },
        )
        return
    }

    HostPage(
        title = "API Keys",
        onBack = onBack,
        trailing = {
            TextButton(
                onClick = { pickerOpen = true },
                enabled = state.isLoaded,
            ) {
                Text(localizedString("Add Key"))
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (profile != null) {
                Spacer(Modifier.height(4.dp))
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
                HostFootnote("Keys in this Profile's .env file. Keys the host gets from its environment or a sign-in still work but aren't listed.")
            }

            when (val status = state.status) {
                APIKeysState.Status.Loading -> HostEmptyState(title = "Loading keys…")
                is APIKeysState.Status.Failed -> HostEmptyState(
                    title = "Couldn't Load Keys",
                    message = status.message,
                    actionLabel = "Try Again",
                    onAction = { scope.launch { model.load() } },
                )
                is APIKeysState.Status.Loaded -> {
                    val sections = state.setSections
                    if (sections.isEmpty() && profile != null) {
                        HostEmptyState(
                            title = localizedString("No keys in %@'s .env", profile),
                            actionLabel = "Add Key",
                            onAction = { pickerOpen = true },
                        )
                    }
                    sections.forEach { section ->
                        HostSectionTitle(settingEnumCategoryTitle(section.category))
                        HostCard {
                            section.keys.forEachIndexed { index, key ->
                                HostClickableRow(
                                    onClick = {
                                        formKeyName = key.name
                                        formOpen = true
                                    },
                                ) {
                                    APIKeyRow(key = key)
                                }
                                if (index != section.keys.lastIndex) HostDivider()
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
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
private fun settingEnumCategoryTitle(category: HermesEnvKey.EnvCategory): String {
    val key = category.titleKey
    return if (key != null) localizedString(key) else category.title
}

@Composable
private fun RowScope.APIKeyRow(key: HermesEnvKey) {
    Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            key.title,
            style = if (key.hasLabel) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            fontWeight = FontWeight.SemiBold,
        )
        if (key.hasLabel) {
            Text(
                key.name,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.secondary,
            )
        }
    }
    key.preview?.let { preview ->
        Text(
            preview,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.secondary,
            maxLines = 1,
        )
    }
}

/** The Add Key sheet (#1318): a custom key and every key the host knows, by category. */
@Composable
private fun APIKeyPickerPage(
    keys: List<HermesEnvKey>,
    profile: String,
    onBack: () -> Unit,
    onPick: (HermesEnvKey?) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val needle = query.trim()
    val shown = if (needle.isEmpty()) {
        keys.filter { !it.isAdvanced }
    } else {
        keys.filter { key ->
            listOf(key.name, key.title, key.description.orEmpty()).any { it.contains(needle, ignoreCase = true) }
        }
    }
    val sections = HermesEnvKey.sections(shown)

    HostPage(title = "Add Key", onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            HostSearchField(
                value = query,
                onValueChange = { query = it },
            )
            HostCard {
                HostClickableRow(onClick = { onPick(null) }) {
                    Text(
                        localizedString("Custom Key…"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            sections.forEach { section ->
                HostSectionTitle(settingEnumCategoryTitle(section.category))
                HostCard {
                    section.keys.forEachIndexed { index, key ->
                        HostClickableRow(onClick = { onPick(key) }) {
                            APIKeyRow(key = key)
                            if (key.isSet) {
                                Text(
                                    localizedString("Already set"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        if (index != section.keys.lastIndex) HostDivider()
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Sets, replaces or removes one key in [profile]'s `.env`; null `key` asks for a custom name too. */
@Composable
private fun APIKeyFormPage(
    key: HermesEnvKey?,
    profile: String,
    model: APIKeysModel,
    onBack: () -> Unit,
    onDone: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var customName by rememberSaveable { mutableStateOf("") }
    var value by rememberSaveable { mutableStateOf("") }
    var isWriting by remember { mutableStateOf(false) }
    var isConfirmingRemove by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val name = key?.name ?: customName.trim()
    val trimmedValue = value.trim()

    fun write(operation: suspend () -> Unit) {
        if (isWriting) return
        isWriting = true
        scope.launch {
            try {
                operation()
                value = ""
                onDone()
            } catch (error: Throwable) {
                failure = error.message.orEmpty()
            }
            isWriting = false
        }
    }

    HostPage(
        title = key?.title ?: "Custom Key",
        onBack = { if (!isWriting) onBack() },
        trailing = {
            TextButton(
                onClick = { write { model.save(name, trimmedValue, profile) } },
                enabled = name.isNotEmpty() && trimmedValue.isNotEmpty() && !isWriting,
            ) {
                Text(localizedString("Save"))
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            if (key == null) {
                HostCard {
                    OutlinedTextField(
                        value = customName,
                        onValueChange = { customName = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(localizedString("Name")) },
                        placeholder = { Text(CustomKeyPlaceholder) },
                        singleLine = true,
                        enabled = !isWriting,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            autoCorrectEnabled = false,
                        ),
                    )
                }
            }
            key?.preview?.let { preview ->
                HostCard {
                    Text(
                        localizedString("Current"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Text(
                        preview,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
            HostCard {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(localizedString("New value")) },
                    singleLine = true,
                    enabled = !isWriting,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                    ),
                )
            }
            Text(
                localizedString("Saved on the server in Profile “%@”. Hermex doesn't keep a copy.", profile),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            if (key?.isSet == true) {
                HostCard {
                    HostClickableRow(
                        enabled = !isWriting,
                        onClick = { isConfirmingRemove = true },
                    ) {
                        Text(
                            localizedString("Remove Key"),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (isConfirmingRemove) {
        AlertDialog(
            onDismissRequest = { isConfirmingRemove = false },
            title = { Text(localizedString("Remove %@?", name)) },
            text = {
                Text(localizedString("Chats on Profile “%@” that use it stop working until a key is set again.", profile))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        isConfirmingRemove = false
                        write { model.remove(name, profile) }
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
    failure?.let { message ->
        AlertDialog(
            onDismissRequest = { failure = null },
            title = { Text(localizedString("Couldn't Update Key")) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { failure = null }) {
                    Text(localizedString("OK"))
                }
            },
        )
    }
}
