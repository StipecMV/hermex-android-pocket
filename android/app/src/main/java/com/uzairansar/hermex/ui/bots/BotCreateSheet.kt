package com.uzairansar.hermex.ui.bots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uzairansar.hermex.data.preferences.modelIdentifier
import com.uzairansar.hermex.data.preferences.normalizedProvider
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.shared.ModelPickerSelection
import com.uzairansar.hermex.ui.shared.SharedModelPickerSurface
import com.uzairansar.hermex.ui.theme.HermexIconButton
import kotlinx.coroutines.launch

/**
 * The New Bot / Duplicate Bot sheet (#566 S4, iOS `BotCreateView`): one full-screen dialog over
 * [BotCreator], showing the face preview, name and slug problem, the source note on a duplicate,
 * the drawn-look picker, the Setup card (role, model, API keys) and the from-scratch
 * Instructions/Skills card. Once a create has started the fields freeze and each step's outcome
 * is listed so a partial failure stays visible instead of closing silently.
 */
@Composable
fun BotCreateSheet(
    creator: BotCreator,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    loadModelCatalog: suspend () -> BotModelCatalog = { BotModelCatalog() },
) {
    val ui by creator.ui.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var showingModel by remember { mutableStateOf(false) }
    val catalog by produceState(BotModelCatalog(), creator) { value = loadModelCatalog() }
    val editable = ui.phase == BotCreatePhase.Editing && !creator.hasStarted
    val creating = ui.phase == BotCreatePhase.Creating

    // iOS `.onChange(of: phase)`: a created bot with nothing needing attention closes the sheet.
    LaunchedEffect(ui.phase, ui.note, ui.outcomes) {
        if (ui.phase == BotCreatePhase.Created && !creator.needsAttention) onDismiss()
    }

    Dialog(
        onDismissRequest = { if (editable) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    HermexIconButton(
                        label = localizedString("Close"),
                        symbol = "x",
                        onClick = {
                            creator.close()
                            onDismiss()
                        },
                        modifier = Modifier.testTag("bot_create_close"),
                        enabled = !creating,
                        tonalContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    )
                    Text(
                        if (creator.isDuplicate) localizedString("Duplicate Bot") else localizedString("New Bot"),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val mark = BotAvatarMark.resolve(creator.name.ifEmpty { ui.title }, ui.appearance)
                    BotAvatarMarkView(
                        shape = mark.shape,
                        colorHex = mark.colorHex,
                        expression = ui.appearance.expressionValue,
                        size = 120.dp,
                        modifier = Modifier.testTag("bot_create_preview"),
                    )
                    OutlinedTextField(
                        value = ui.title,
                        onValueChange = creator::setTitle,
                        modifier = Modifier.fillMaxWidth().testTag("bot_create_title"),
                        enabled = editable,
                        singleLine = true,
                        isError = creator.nameProblem != null,
                        label = { Text(localizedString("Name your bot")) },
                        supportingText = {
                            val problem = creator.nameProblem
                            when {
                                problem != null -> Text(localizedString(problem, creator.name.ifEmpty { ui.title.trim() }))
                                creator.name.isNotEmpty() -> Text(creator.name)
                                else -> null
                            }
                        },
                    )
                    if (creator.isDuplicate) {
                        Text(
                            localizedString(
                                "Copies %@’s instructions, settings and skills. Its chat stays with the original.",
                                ui.title.removeSuffix(" copy"),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (ui.outcomes.isNotEmpty()) {
                        BotCreateResults(ui)
                    }
                    SectionLabel(localizedString("Look"))
                    BotAppearanceSection(
                        profile = creator.name.ifEmpty { ui.title.trim() },
                        appearance = ui.appearance,
                        enabled = editable && !creating,
                        onShape = creator::setShape,
                        onColor = creator::setColor,
                        onExpression = creator::setExpression,
                        onReset = creator::resetAppearance,
                        showPhoto = false,
                    )
                    SectionLabel(localizedString("Setup"))
                    OutlinedTextField(
                        value = ui.role,
                        onValueChange = creator::setRole,
                        modifier = Modifier.fillMaxWidth().testTag("bot_create_role"),
                        enabled = editable,
                        minLines = 1,
                        maxLines = 3,
                        label = { Text(localizedString("What this bot is for (optional)")) },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().testTag("bot_create_model_row"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            localizedString("Model"),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        TextButton(
                            onClick = { showingModel = true },
                            enabled = editable,
                            modifier = Modifier.testTag("bot_create_model"),
                        ) {
                            Text(ui.model?.let { BotModelLabels.modelName(it, catalog.models) } ?: localizedString("Host default"))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            localizedString("Use this Hermes’s API keys"),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Switch(
                            checked = ui.sharesCredentials,
                            onCheckedChange = creator::setSharesCredentials,
                            enabled = editable,
                            modifier = Modifier.testTag("bot_create_share_auth"),
                        )
                    }
                    if (!ui.sharesCredentials) {
                        Text(
                            localizedString(
                                "The bot starts with no API keys. Add them in Hermes Desktop before it can answer.",
                            ),
                            modifier = Modifier.fillMaxWidth(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!creator.isDuplicate) {
                        SectionLabel(localizedString("Instructions"))
                        OutlinedTextField(
                            value = ui.instructions,
                            onValueChange = creator::setInstructions,
                            modifier = Modifier.fillMaxWidth().testTag("bot_create_instructions"),
                            enabled = editable,
                            minLines = 4,
                            maxLines = 8,
                            label = { Text(localizedString("How this bot should work (optional)")) },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                localizedString("Start without bundled skills"),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Switch(
                                checked = ui.skipsBundledSkills,
                                onCheckedChange = creator::setSkipsBundledSkills,
                                enabled = editable,
                                modifier = Modifier.testTag("bot_create_skip_skills"),
                            )
                        }
                    }
                }
                if (ui.outcomes.isNotEmpty() && ui.phase == BotCreatePhase.Editing) {
                    Text(
                        localizedString("Needs Attention"),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Button(
                    onClick = {
                        if (ui.phase == BotCreatePhase.Created) onDismiss() else scope.launch { creator.create() }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 12.dp)
                        .testTag("bot_create_submit"),
                    enabled = if (ui.phase == BotCreatePhase.Created) true else creator.canCreate,
                ) {
                    if (creating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text(
                            when {
                                ui.phase == BotCreatePhase.Created -> localizedString("Done")
                                creator.hasStarted -> localizedString("Try Again")
                                creator.isDuplicate -> localizedString("Duplicate")
                                else -> localizedString("Create")
                            },
                        )
                    }
                }
            }
        }
    }

    if (showingModel) {
        val groups = remember(catalog, "bot_create_model") {
            ModelPickerSelection.groups(catalog.models, catalog.providers, "", idPrefix = "bot-create-model")
        }
        var searchText by rememberSaveable { mutableStateOf("") }
        val filteredGroups = remember(catalog, searchText) {
            ModelPickerSelection.groups(catalog.models, catalog.providers, searchText, idPrefix = "bot-create-model")
        }
        AlertDialog(
            modifier = Modifier.testTag("bot_create_model_sheet"),
            onDismissRequest = { showingModel = false },
            title = { Text(localizedString("Choose Model")) },
            text = {
                SharedModelPickerSurface(
                    query = searchText,
                    onQueryChange = { searchText = it },
                    groups = if (searchText.isBlank()) groups else filteredGroups,
                    hasCatalogModels = catalog.models.isNotEmpty(),
                    isSelected = { model ->
                        ui.model?.let { selected ->
                            selected.id.equals(model.modelIdentifier, ignoreCase = true) &&
                                (selected.provider.equals(model.normalizedProvider, ignoreCase = true))
                        } == true
                    },
                    onSelect = { model ->
                        creator.setModel(model.modelIdentifier, model.normalizedProvider)
                        showingModel = false
                    },
                    searchTestTag = "bot_create_model_search",
                    listTestTag = "bot_create_model_list",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    creator.setModel(null, null)
                    showingModel = false
                }) {
                    Text(localizedString("Host default"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showingModel = false }) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }
}

@Composable
private fun BotCreateResults(ui: BotCreateState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("bot_create_results"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            when {
                ui.phase == BotCreatePhase.Created && ui.note != null -> localizedString("Created, with a note")
                ui.phase == BotCreatePhase.Created -> localizedString("Created")
                else -> localizedString("Needs Attention")
            },
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        BotCreateStep.entries.forEach { step ->
            val outcome = ui.outcomes[step] ?: return@forEach
            Text(
                "${localizedString(step.title)} · ${
                    when (outcome) {
                        BotCreatorOutcome.Done -> localizedString("Done")
                        BotCreatorOutcome.Uncertain -> localizedString("Outcome Uncertain")
                        is BotCreatorOutcome.Failed -> outcome.message
                    }
                }",
                style = MaterialTheme.typography.bodySmall,
                color = if (outcome is BotCreatorOutcome.Done) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
        }
        ui.note?.let { note ->
            Text(
                note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SectionLabel(title: String) {
    Text(
        title,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.SemiBold,
    )
}
