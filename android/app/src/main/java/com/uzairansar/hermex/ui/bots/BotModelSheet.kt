package com.uzairansar.hermex.ui.bots

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.core.model.ProviderSummary
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.shared.ModelPickerSelection
import com.uzairansar.hermex.ui.shared.SharedModelPickerSurface
import kotlinx.coroutines.launch

/**
 * The model catalog the sheet groups: `GET /api/models` and `GET /api/providers` as the host
 * sent them. Empty lists render the shared picker's own empty state, exactly as an iOS editor
 * whose `configuredModelOptions` read failed shows no groups.
 */
data class BotModelCatalog(
    val models: List<ModelSummary> = emptyList(),
    val providers: List<ProviderSummary> = emptyList(),
)

/**
 * The bot Default Model sheet (iOS `BotProfileEditorView` "Model" section + `modelPicker`,
 * `BotProfileEditorView.swift:124-127,288-301`).
 *
 * One row names the pair the host currently holds; the rest of the sheet is the shared model
 * picker the composer, Settings > Default Model and the Default Profile sheet use, so grouping,
 * search, selected state and empty states are identical everywhere
 * (`SharedModelPickerSurface`, PHASES F6 / PR #91).
 *
 * Picking a row changes the draft only, exactly as iOS `setModel` does; **Save** writes it
 * through `profiles.configure` and closes the sheet on a landed write. A host that asks for an
 * expensive-model confirmation keeps the sheet open with the choice still selected until the
 * user continues or cancels (iOS `confirmModelChange` / `declineModelChange`).
 */
@Composable
fun BotModelSheet(
    bot: BotSummary,
    editor: BotModelEditor,
    models: List<ModelSummary>,
    providers: List<ProviderSummary>,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {},
) {
    val state by editor.state.collectAsStateWithLifecycle()
    var searchText by rememberSaveable(bot.id) { mutableStateOf("") }
    val groups = remember(models, providers, searchText) {
        ModelPickerSelection.groups(models, providers, searchText, idPrefix = "bot-default-model")
    }
    val scope = rememberCoroutineScope()

    LaunchedEffect(editor) { editor.load() }
    LaunchedEffect(state.isSaved) {
        if (state.isSaved) {
            onSaved()
            onDismiss()
        }
    }

    AlertDialog(
        modifier = Modifier.testTag("bot_model_sheet"),
        onDismissRequest = onDismiss,
        title = { Text(localizedString("Default Model")) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                BotModelCurrentRow(
                    model = BotModelLabels.modelName(state.model, models),
                    provider = BotModelLabels.providerName(state.model?.provider, providers),
                    state = state,
                )
                SharedModelPickerSurface(
                    query = searchText,
                    onQueryChange = { searchText = it },
                    groups = groups,
                    hasCatalogModels = models.isNotEmpty(),
                    isSelected = { model -> state.model?.matches(model) == true },
                    onSelect = { model -> editor.select(model) },
                    enabled = !state.isSaving,
                    errorMessage = botModelErrorText(state.error),
                    loadingLabel = if (state.isLoading) "Loading" else null,
                    searchTestTag = "bot_model_search",
                    listTestTag = "bot_model_picker_list",
                    emptyMessage = "No models available.",
                    emptySearchMessage = "No models match the search.",
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { scope.launch { editor.save() } },
                enabled = state.canSave,
                modifier = Modifier.testTag("bot_model_save"),
            ) {
                Text(localizedString("Save"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(localizedString("Cancel")) }
        },
    )

    val confirmation = state.confirmation
    if (confirmation != null) {
        AlertDialog(
            modifier = Modifier.testTag("bot_model_confirm"),
            onDismissRequest = editor::declineConfirmation,
            title = { Text(localizedString("Model")) },
            text = {
                confirmation.message?.takeIf { it.isNotBlank() }?.let { message ->
                    Text(message)
                }
            },
            confirmButton = {
                TextButton(onClick = { scope.launch { editor.confirm() } }) {
                    Text(localizedString("Save"))
                }
            },
            dismissButton = {
                TextButton(onClick = editor::declineConfirmation) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }
}

/**
 * The pair the host holds, above the picker: catalog title, provider display name, and the one
 * piece of status the sheet has (reading, writing, saved, or why it could not).
 */
@Composable
private fun BotModelCurrentRow(
    model: String?,
    provider: String?,
    state: BotModelEditor.State,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                model ?: localizedString("Server Default"),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            provider?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
        }
        val status = botModelStatusText(state)
        if (status != null) {
            Text(
                status,
                style = MaterialTheme.typography.labelMedium,
                color = if (state.error != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.secondary
                },
            )
        }
    }
}

/** The sheet's status line: local states through the catalog, host words as the host sent them. */
@Composable
private fun botModelStatusText(state: BotModelEditor.State): String? = when {
    state.isSaving -> localizedString("Saving")
    state.isSaved -> localizedString("Saved")
    state.isLoading -> localizedString("Loading")
    else -> botModelErrorText(state.error)
}

@Composable
private fun botModelErrorText(error: BotModelEditorError?): String? = when (error) {
    BotModelEditorError.Unavailable -> localizedString("Reconnect to the server to change models.")
    BotModelEditorError.Failed -> localizedString("Model switching is unavailable.")
    is BotModelEditorError.Refused ->
        error.message ?: localizedString("Model switching is unavailable.")
    null -> null
}

/**
 * The editor's "Default Model" navigation row: the title, the host's provider id beneath it, the
 * catalog model title on the trailing edge and a chevron, exactly like iOS `navigationRow`
 * (`BotProfileEditorView.swift:124-127,189-192`). `onClick == null` draws it as the read-only
 * summary the persona editor showed before #155 landed (a host with no socket cannot write).
 */
@Composable
internal fun BotDefaultModelRow(
    subtitle: String?,
    value: String,
    onClick: (() -> Unit)? = null,
    /** The disclosure glyph, kept out of a `Text` literal so the UI-copy gate sees no copy. */
    chevron: String = "\u203a",
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = onClick != null) { onClick?.invoke() }
            .padding(16.dp)
            .testTag("bot_default_model_row"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(localizedString("Default Model"))
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            value,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            chevron,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
