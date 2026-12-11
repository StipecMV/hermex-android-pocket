package com.uzairansar.hermex.ui.bots

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uzairansar.hermex.transport.HermesProfileCalls
import com.uzairansar.hermex.ui.localization.localizedString
import kotlinx.coroutines.launch

/**
 * The bot detail sheet's persona editor (iOS `BotProfileEditorView`): the appearance (shape,
 * colour, expression, reset), the display name, the description and the instructions (the host's
 * `soul`), loaded over `profiles.describe` and written over `profiles.configure` by
 * [BotProfileEditorState].
 *
 * The **Model** section is iOS's `navigationRow` (`BotProfileEditorView.swift:124-127`): it names
 * the pair the host holds and opens the Default Model sheet ([BotModelSheet], #155) — one editor
 * carrying identity, persona and model, as iOS has. [loadCatalog] supplies the `/api/models`
 * titles the row prints (iOS `modelGroups`); [onEditModel] is null when no socket can carry the
 * write, which draws the row as a read-only summary.
 *
 * The avatar photo is the remaining slice, so this sheet shows what it can actually write rather
 * than a control that would do nothing.
 *
 * The roster opens it with `rememberBotProfileEditorState(BotProfileSeed.from(row)!!, wire)`;
 * [wire] is the editor's own `HostProfileSession` — a `HermesSocketProfileCalls` over a host
 * socket `SessionListRoute` opens for the sheet and closes when it goes away.
 */
@Composable
fun rememberBotProfileEditorState(
    seed: BotProfileSeed,
    wire: BotProfileWire,
): BotProfileEditorState = remember(seed, wire) { BotProfileEditorState(seed, wire) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BotProfileEditorSheet(
    state: BotProfileEditorState,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    loadCatalog: (suspend () -> BotModelCatalog)? = null,
    onEditModel: (() -> Unit)? = null,
) {
    val ui by state.ui.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var catalog by remember(state) { mutableStateOf(BotModelCatalog()) }

    LaunchedEffect(state) { state.load() }
    LaunchedEffect(state, loadCatalog) {
        if (loadCatalog != null) catalog = loadCatalog()
    }

    ModalBottomSheet(
        onDismissRequest = {
            state.close()
            onDismiss()
        },
        sheetState = sheetState,
        modifier = modifier.testTag("bot_profile_editor"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        ui.title.ifBlank { ui.profile },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    // The canonical Profile name addresses every call; Desktop's title is only a look.
                    Text(
                        ui.profile,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { state.close(); onDismiss() }) {
                    Text(localizedString("Close"))
                }
                TextButton(
                    modifier = Modifier.testTag("bot_profile_save"),
                    enabled = state.canSave(),
                    onClick = { scope.launch { state.save() } },
                ) {
                    Text(localizedString("Save"))
                }
            }

            when (val status = ui.status) {
                BotProfileEditorState.Status.Idle,
                BotProfileEditorState.Status.Loading,
                -> Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(strokeWidth = 2.dp)
                }

                is BotProfileEditorState.Status.Failed -> Text(
                    status.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )

                BotProfileEditorState.Status.Loaded -> EditorFields(state, ui, catalog, onEditModel)
            }
        }
    }
}

@Composable
private fun EditorFields(
    state: BotProfileEditorState,
    ui: BotProfileEditorState.Ui,
    catalog: BotModelCatalog,
    onEditModel: (() -> Unit)?,
) {
    val enabled = !ui.isSaving
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var photoError by remember { mutableStateOf<String?>(null) }
    // A `localizedString` helper cannot be called from a launcher callback, so read the copy now.
    val photoErrorMessage = localizedString("Could not decode this image.")
    // iOS `photosPicker(isPresented:...)` on the hero avatar: one image, encoded by
    // `BotAvatarPhoto` into the `data:` URL the host's asset cap admits.
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val dataUrl = BotAvatarPhoto.dataUrl(context, uri)
            if (dataUrl != null && HermesProfileCalls.isAvatarDataAdmissible(dataUrl)) {
                state.selectAvatar(dataUrl)
            } else {
                photoError = photoErrorMessage
            }
        }
    }

    SectionLabel(localizedString("Identity"))
    OutlinedTextField(
        value = ui.title,
        onValueChange = state::setTitle,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("bot_profile_title"),
        enabled = enabled,
        singleLine = true,
        label = { Text(localizedString("Display Name")) },
    )
    FieldOutcome(ui.outcomes[BotProfileEditorState.Field.Title])

    // iOS `BotProfileEditorView.swift:102-103`: Identity then Appearance, before the prose.
    SectionLabel(localizedString("Appearance"))
    BotAppearanceSection(
        profile = ui.profile,
        appearance = ui.appearance,
        enabled = enabled,
        onShape = state::setShape,
        onColor = state::setColor,
        onExpression = state::setExpression,
        onReset = state::resetAppearance,
        photoDataUrl = ui.photoDataUrl,
        onChoosePhoto = {
            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        onRemovePhoto = state::removeAvatar,
    )
    FieldOutcome(ui.outcomes[BotProfileEditorState.Field.Appearance])
    FieldOutcome(ui.outcomes[BotProfileEditorState.Field.Avatar])
    if (photoError != null) {
        Text(
            photoError.orEmpty(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
        )
    }

    SectionLabel(localizedString("Description"))
    OutlinedTextField(
        value = ui.description,
        onValueChange = state::setDescription,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("bot_profile_description"),
        enabled = enabled,
        minLines = 2,
        maxLines = 4,
        label = { Text(localizedString("Description")) },
    )
    FieldOutcome(ui.outcomes[BotProfileEditorState.Field.Description])

    OutlinedTextField(
        value = ui.instructions,
        onValueChange = state::setInstructions,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 130.dp)
            .testTag("bot_profile_instructions"),
        enabled = enabled,
        label = { Text(localizedString("Instructions")) },
    )
    FieldOutcome(ui.outcomes[BotProfileEditorState.Field.Instructions])
    // iOS says so on the same card: `soul` is written whole, never merged.
    Text(
        localizedString("Saving replaces this Profile’s complete instructions."),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    SectionLabel(localizedString("Model"))
    // iOS `navigationRow(..., value: editor.draft.model?.displayName ?? "—")`: the describe-read
    // pair is authoritative, and the row is where the picker opens.
    val model = BotDefaultModel.from(ui.model, ui.modelProvider)
    BotDefaultModelRow(
        subtitle = model?.provider,
        value = BotModelLabels.modelName(model, catalog.models) ?: "\u2014",
        onClick = onEditModel,
    )

    // iOS `BotProfileEditorView.swift:129-134`: three disclosure rows, one picker each.
    SectionLabel(localizedString("Capabilities"))
    BotCapabilitiesSection(
        skills = ui.skills,
        toolsets = ui.toolsets,
        mcpServers = ui.mcpServers,
        enabled = enabled,
        onEnabled = state::setEnabled,
    )
    FieldOutcome(ui.outcomes[BotProfileEditorState.Field.Skills])
    FieldOutcome(ui.outcomes[BotProfileEditorState.Field.Toolsets])
    FieldOutcome(ui.outcomes[BotProfileEditorState.Field.McpServers])
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        modifier = Modifier.padding(top = 4.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.secondary,
    )
}

/** One section's last save, in the host's terms: saved, or the message that refused it. */
@Composable
private fun FieldOutcome(outcome: BotProfileEditorState.Outcome?) {
    when (outcome) {
        null -> Unit
        BotProfileEditorState.Outcome.Saved -> Text(
            localizedString("Saved"),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
        )

        is BotProfileEditorState.Outcome.Failed -> Text(
            outcome.message,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}
