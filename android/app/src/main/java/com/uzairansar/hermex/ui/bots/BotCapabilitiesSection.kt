package com.uzairansar.hermex.ui.bots

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.transport.HermesProfileCapability
import com.uzairansar.hermex.ui.localization.localizedString

/**
 * The bot editor's **Capabilities** card (iOS `BotProfileEditorView.swift:129-134`): three
 * disclosure rows — Skills, Toolsets, MCP servers — each naming how many grants are on and the
 * first three names, and each opening iOS's capability picker (`:268-286`): one toggle per row
 * with its detail line, and a Done button that closes the sheet.
 *
 * A toggle edits the draft only; the editor's Save writes the three lists (iOS
 * `BotProfileEditor.changes(for:)`). The rows are plain summaries, exactly as iOS draws them —
 * no counts are invented for a list the host did not send.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BotCapabilitiesSection(
    skills: List<HermesProfileCapability>,
    toolsets: List<HermesProfileCapability>,
    mcpServers: List<HermesProfileCapability>,
    enabled: Boolean,
    onEnabled: (BotProfileEditorState.Field, String, Boolean) -> Unit,
) {
    var open by remember { mutableStateOf<BotProfileEditorState.Field?>(null) }

    Column(modifier = Modifier.fillMaxWidth().testTag("bot_capabilities")) {
        CapabilityRow(BotProfileEditorState.Field.Skills, skills, SkillSymbol, enabled) { open = it }
        CapabilityRow(BotProfileEditorState.Field.Toolsets, toolsets, ToolsetSymbol, enabled) { open = it }
        CapabilityRow(BotProfileEditorState.Field.McpServers, mcpServers, McpSymbol, enabled) { open = it }
    }

    val field = open ?: return
    val values = when (field) {
        BotProfileEditorState.Field.Skills -> skills
        BotProfileEditorState.Field.Toolsets -> toolsets
        else -> mcpServers
    }
    ModalBottomSheet(
        onDismissRequest = { open = null },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag("bot_capability_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionTitle(
                    localizedString(field.capabilityTitle),
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    modifier = Modifier.testTag("bot_capability_done"),
                    onClick = { open = null },
                ) {
                    Text(localizedString("Done"))
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                values.forEach { item ->
                    CapabilityToggle(
                        item = item,
                        enabled = enabled,
                        onToggle = { on -> onEnabled(field, item.id, on) },
                    )
                }
            }
        }
    }
}

/** iOS `navigationRow` for one capability list: title, the first three enabled names, `on/total`. */
@Composable
private fun CapabilityRow(
    field: BotProfileEditorState.Field,
    values: List<HermesProfileCapability>,
    symbol: String,
    enabled: Boolean,
    onOpen: (BotProfileEditorState.Field) -> Unit,
) {
    val on = values.count { it.enabled }
    val subtitle = values.filter { it.enabled }.map { it.name }.take(PreviewNames).joinToString(", ")
    // iOS prints "\(enabled)/\(total)" verbatim, not as localized copy.
    val count = "$on/${values.size}"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onOpen(field) }
            .padding(16.dp)
            .testTag("bot_capability_${field.name.lowercase()}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            symbol,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(localizedString(field.capabilityTitle))
            if (subtitle.isNotEmpty()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        // iOS prints "\(enabled)/\(total)" verbatim, not as localized copy.
        Text(
            count,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            Chevron,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** iOS `Toggle` in the capability picker: the name, its detail line, and the grant. */
@Composable
private fun CapabilityToggle(
    item: HermesProfileCapability,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onToggle(!item.enabled) }
            .padding(vertical = 12.dp)
            .testTag("bot_capability_toggle_${item.id}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.name)
            item.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = item.enabled,
            onCheckedChange = if (enabled) onToggle else null,
        )
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier,
        style = MaterialTheme.typography.titleMedium,
    )
}

/** iOS `capabilityRow(_:)` names at most three enabled capabilities before the count. */
private const val PreviewNames = 3

/** iOS `chevron.forward`; a parameter so no literal reaches a `Text` as copy. */
private const val Chevron = "\u203a"

/** iOS `sparkles` on Skills. */
private const val SkillSymbol = "\u2726"

/** iOS `wrench.and.screwdriver` on Toolsets. */
private const val ToolsetSymbol = "\u2692"

/** iOS `server.rack` on MCP servers. */
private const val McpSymbol = "\u25a4"

/** iOS `BotProfileEditor.Field.title` for the three lists this card edits. */
private val BotProfileEditorState.Field.capabilityTitle: String
    get() = when (this) {
        BotProfileEditorState.Field.Skills -> "Skills"
        BotProfileEditorState.Field.Toolsets -> "Toolsets"
        else -> "MCP servers"
    }
