package com.uzairansar.hermex.ui.review

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.ui.localization.localizedPluralString
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.theme.HermexPillButton

/**
 * The Comment… sheet on the diff and source surfaces: names the captured lines and
 * takes an optional note. Add hands the note to the host, which turns its own
 * `ReviewCommentComposer` context into draft Markdown, so a context the host already
 * dropped (a refresh) adds nothing. Cancel and dismiss add nothing either.
 *
 * Port of iOS `HermesMobile/Features/Workspace/ReviewDiff/ReviewCommentSheet.swift`.
 */
@Composable
fun ReviewCommentSheet(
    commentContext: ReviewCommentContext,
    onAdd: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var comment by remember(commentContext) { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(commentContext) {
        runCatching { focusRequester.requestFocus() }
    }
    val accessibilityHeading = when (val lines = commentContext.lines) {
        null -> localizedString("Comment")
        else -> if (lines.first == lines.second) {
            localizedString("Comment on line %lld", lines.first)
        } else {
            localizedString("Comment on lines %lld to %lld", lines.first, lines.second)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(localizedString("Comment")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = commentContext.sheetHeading(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = accessibilityHeading },
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.secondary,
                )
                OutlinedTextField(
                    value = comment,
                    onValueChange = { comment = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                    placeholder = { Text(localizedString("Add a comment (optional)")) },
                    minLines = 1,
                    maxLines = 6,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(comment) }) {
                Text(localizedString("Add"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(localizedString("Cancel"))
            }
        },
    )
}

/**
 * The selection bar's action row: count, Clear, optional Copy (source) and Comment…
 * when the host has a chat draft to add to. Port of iOS `GitDiffView.selectionBar` and
 * `SourceFileSurface.selectionBar`.
 */
@Composable
fun ReviewCommentSelectionBar(
    count: Int,
    onClear: () -> Unit,
    onCopy: (() -> Unit)? = null,
    onComment: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val label = if (count == 1) {
            localizedString("1 line selected")
        } else {
            localizedString("%lld lines selected", count)
        }
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Spacer(Modifier.width(4.dp))
        TextButton(onClick = onClear) {
            Text(localizedString("Clear"), style = MaterialTheme.typography.labelMedium)
        }
        if (onCopy != null) {
            HermexPillButton(
                label = localizedString("Copy"),
                onClick = onCopy,
                filled = onComment == null,
            )
        }
        if (onComment != null) {
            HermexPillButton(
                label = localizedString("Comment\u2026"),
                onClick = onComment,
                filled = true,
            )
        }
    }
}

/**
 * The selection bar's quiet state once this surface has added comments and nothing is
 * selected. Back to Chat shows only when the host can close back to the chat.
 * Port of iOS `ReviewCommentStatusBar`.
 */
@Composable
fun ReviewCommentStatusBar(
    addedCount: Int,
    onReturnToChat: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = localizedPluralString("%lld comments added", addedCount),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        if (onReturnToChat != null) {
            HermexPillButton(
                label = localizedString("Back to Chat"),
                onClick = onReturnToChat,
                filled = true,
            )
        }
    }
}
