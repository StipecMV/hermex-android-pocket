package com.uzairansar.hermex.ui.bots

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.localization.localizedStringFormat
import com.uzairansar.hermex.ui.theme.HermexSurfaceLevel
import com.uzairansar.hermex.ui.theme.hermexGlass

/**
 * A bot turn's work in the Sessions log-row style: the reasoning row above the tool rows,
 * both behind the shared "Thinking and Tool Cards" setting (iOS `BotActivityBlocksView`,
 * commit `6f3abb3a`). The setting is passed in rather than read here, so a caller that
 * already holds the display settings never reads preferences twice.
 */
@Composable
fun BotActivityBlocks(
    reasoning: String?,
    toolCalls: List<BotToolRow>,
    showCards: Boolean,
    startsExpanded: Boolean = false,
    isLive: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (!showCards) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("bot_activity"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!reasoning.isNullOrBlank()) {
            BotReasoningRow(reasoning = reasoning, startsExpanded = startsExpanded, isLive = isLive)
        }
        if (toolCalls.isNotEmpty()) {
            BotToolGroup(toolCalls = toolCalls, startsExpanded = startsExpanded, isLive = isLive)
        }
    }
}

/** The model-supplied reasoning as a collapsible row; long-press copies the block. */
@Composable
fun BotReasoningRow(
    reasoning: String,
    startsExpanded: Boolean,
    isLive: Boolean,
    modifier: Modifier = Modifier,
) {
    var toggled by remember(reasoning) { mutableStateOf<Boolean?>(null) }
    val expanded = toggled ?: startsExpanded
    val context = LocalContext.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .hermexGlass(
                shape = RoundedCornerShape(10.dp),
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Raised,
            )
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(if (expanded) 8.dp else 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = { toggled = !expanded },
                    onLongClick = { context.copyText("Thinking", reasoning) },
                ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isLive) "\u25cf" else "\u2726",
                modifier = Modifier.width(16.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
            Text(
                text = localizedString("Thinking"),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = if (expanded) "\u2303" else "\u2304",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (expanded) {
            Text(
                text = reasoning,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The turn's tool rows: one summary row, expandable to every call with its arguments and
 * result. Tool output is text only, as on iOS.
 */
@Composable
fun BotToolGroup(
    toolCalls: List<BotToolRow>,
    startsExpanded: Boolean,
    isLive: Boolean,
    modifier: Modifier = Modifier,
) {
    var toggled by remember(toolCalls.size, toolCalls.lastOrNull()?.status) { mutableStateOf<Boolean?>(null) }
    val expanded = toggled ?: startsExpanded
    val hasFailure = toolCalls.any { it.status == BotToolStatus.Failure }
    val accentColor = if (hasFailure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
    val context = LocalContext.current
    val toolLabel = localizedString("Tool")
    Column(
        modifier = modifier
            .fillMaxWidth()
            .hermexGlass(
                shape = RoundedCornerShape(10.dp),
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Raised,
            )
            .padding(horizontal = 10.dp, vertical = 9.dp)
            .testTag("bot_tool_group"),
        verticalArrangement = Arrangement.spacedBy(if (expanded) 8.dp else 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = { toggled = !expanded },
                    onLongClick = {
                        context.copyText(
                            toolLabel,
                            toolCalls.joinToString("\n\n") { it.copyText() },
                        )
                    },
                ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (hasFailure) "!" else "\u2692",
                modifier = Modifier.width(18.dp),
                style = MaterialTheme.typography.labelMedium,
                color = accentColor,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = if (toolCalls.size == 1) localizedString("Tool") else localizedStringFormat("%lld tools", toolCalls.size),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                text = toolCalls.joinToString(", ") { it.displayName },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            when {
                hasFailure -> BotStatusPill(localizedString("Failed"), accentColor)
                isLive && toolCalls.any { !it.isCompleted } -> BotStatusPill(localizedString("Running"), accentColor)
            }
            Text(
                text = if (expanded) "\u2303" else "\u2304",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                toolCalls.forEach { tool -> BotToolRowCard(tool) }
            }
        }
    }
}

@Composable
private fun BotToolRowCard(tool: BotToolRow, modifier: Modifier = Modifier) {
    var expanded by remember(tool.id) { mutableStateOf(false) }
    val accentColor = if (tool.status == BotToolStatus.Failure) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.secondary
    }
    val context = LocalContext.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .hermexGlass(
                shape = RoundedCornerShape(9.dp),
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Base,
            )
            .padding(horizontal = 9.dp, vertical = if (expanded) 8.dp else 7.dp),
        verticalArrangement = Arrangement.spacedBy(if (expanded) 8.dp else 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = { expanded = !expanded },
                    onLongClick = { context.copyText(tool.displayName, tool.copyText()) },
                ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (tool.status == BotToolStatus.Failure) "!" else "\u2692",
                modifier = Modifier.width(18.dp),
                style = MaterialTheme.typography.labelMedium,
                color = accentColor,
            )
            Text(
                text = tool.displayName,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            tool.detailLine()?.let { detail ->
                Text(
                    text = detail,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BotStatusPill(
                text = when (tool.status) {
                    BotToolStatus.Running -> localizedString("Running")
                    BotToolStatus.Success -> localizedString("Completed")
                    BotToolStatus.Failure -> localizedString("Failed")
                },
                color = accentColor,
            )
            Text(
                text = if (expanded) "\u2303" else "\u2304",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                tool.argumentsText()?.let { arguments ->
                    Text(
                        text = arguments,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                tool.preview?.let { result ->
                    Text(
                        text = result,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * The bot's plan as one log row: `Plan`, then `2 of 5 · current step`. Expanding lists
 * every item with its state; long-press copies the list (iOS `BotPlanRowView`).
 */
@Composable
fun BotPlanRow(
    plan: BotPlan,
    modifier: Modifier = Modifier,
    startsExpanded: Boolean = false,
) {
    var toggled by remember(plan.revision) { mutableStateOf<Boolean?>(null) }
    val expanded = toggled ?: startsExpanded
    val context = LocalContext.current
    val progress = localizedStringFormat("%lld of %lld", plan.completedCount, plan.items.size)
    val current = plan.current
    val detail = current?.let { "$progress \u00b7 ${it.content}" } ?: progress
    val planLabel = localizedString("Plan")
    val planDescription = localizedStringFormat("Plan, %@", detail)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .hermexGlass(
                shape = RoundedCornerShape(10.dp),
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Raised,
            )
            .padding(horizontal = 10.dp, vertical = 9.dp)
            .semantics { contentDescription = planDescription }
            .testTag("bot_plan"),
        verticalArrangement = Arrangement.spacedBy(if (expanded) 4.dp else 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = { toggled = !expanded },
                    onLongClick = { context.copyText(planLabel, BotActivityPresentation.planCopyText(plan)) },
                ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = localizedString("Plan"),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = detail,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (expanded) "\u2303" else "\u2304",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (expanded) {
            plan.items.forEach { item -> BotPlanItemRow(item) }
        }
    }
}

@Composable
private fun BotPlanItemRow(item: BotPlan.Item, modifier: Modifier = Modifier) {
    val status = localizedString(BotActivityPresentation.planStatusKey(item.status))
    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = "$status: ${item.content}" },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (item.isDone) "\u2713" else if (item.status == "in_progress") "\u25d1" else "\u25cb",
            modifier = Modifier.width(14.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (item.status == "in_progress") {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.secondary
            },
        )
        Text(
            text = item.content,
            style = MaterialTheme.typography.labelSmall,
            color = if (item.isDone) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            textDecoration = if (item.isDone) TextDecoration.LineThrough else null,
        )
    }
}

/** Keyed notices and memory review notes above the composer (iOS `BotChatStatusView`). */
@Composable
fun BotActivityNotices(
    notices: List<BotNotice>,
    memoryNotes: List<String>,
    modifier: Modifier = Modifier,
) {
    if (notices.isEmpty() && memoryNotes.isEmpty()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("bot_notices"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        notices.forEach { notice ->
            BotNoticeRow(text = notice.text, isWarning = notice.isWarning)
        }
        memoryNotes.forEach { note ->
            BotNoticeRow(text = note, isWarning = false)
        }
    }
}

@Composable
private fun BotNoticeRow(text: String, isWarning: Boolean, modifier: Modifier = Modifier) {
    val color = if (isWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
    Row(
        modifier = modifier
            .fillMaxWidth()
            .hermexGlass(
                shape = RoundedCornerShape(10.dp),
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Raised,
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (isWarning) "\u26a0" else "\u2139",
            modifier = Modifier.width(16.dp),
            style = MaterialTheme.typography.labelMedium,
            color = color,
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * The working label above the composer: `status.update`'s text while the bot works
 * (compacting, compressing), else the plain "Working" (iOS `BotChatStatusView.turnText`).
 */
@Composable
fun BotWorkStatus(
    workStatus: String?,
    isRunning: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!isRunning && workStatus.isNullOrBlank()) return
    Text(
        text = localizedString(BotActivityPresentation.workLabel(workStatus)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("bot_work_status"),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.secondary,
    )
}

@Composable
private fun BotStatusPill(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.12f),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/* ---------------------------------------------------------------- copy helpers */

/** iOS long-press copy: the row's own text goes straight to the pasteboard. */
private fun Context.copyText(label: String, text: String) {
    if (text.isBlank()) return
    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun BotToolRow.detailLine(): String? =
    preview?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()?.take(120)
        ?: args?.get("command")?.let { it.toString().trim().trim('"') }?.takeIf { it.isNotBlank() }

private fun BotToolRow.argumentsText(): String? {
    val arguments = args ?: return null
    if (arguments.isEmpty()) return null
    return arguments.entries.sortedBy { it.key }.joinToString("\n") { (key, value) ->
        "${key}: ${value.toString().trim().trim('"')}"
    }
}

private fun BotToolRow.copyText(): String {
    val lines = mutableListOf<String>()
    lines += displayName
    detailLine()?.let { lines += it }
    argumentsText()?.let { lines += it }
    preview?.let { lines += it }
    return lines.joinToString("\n")
}
