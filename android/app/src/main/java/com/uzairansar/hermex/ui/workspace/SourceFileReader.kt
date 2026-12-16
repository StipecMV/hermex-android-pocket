package com.uzairansar.hermex.ui.workspace

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.review.ReviewCommentComposer
import com.uzairansar.hermex.ui.review.ReviewCommentSelectionBar
import com.uzairansar.hermex.ui.review.ReviewCommentSheet
import com.uzairansar.hermex.ui.review.ReviewCommentStatusBar
import com.uzairansar.hermex.ui.review.ReviewDiffSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

/**
 * A workspace text file on the source surface: line gutter, optional wrap, syntax
 * colour for the rows on screen, and a quiet Plain text chip when no grammar
 * applies. Port of iOS `SourceFileSurface` / `SourceFileViewModel` (windowed
 * highlighting with overscan, re-requested only after scrolling twenty rows).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SourceFileReader(
    content: String,
    path: String,
    serverLanguage: String?,
    wrapsLines: Boolean,
    modifier: Modifier = Modifier,
    /** Appends a comment and its quoted lines to the chat draft. Nil hides Comment…. */
    onAddToPrompt: ((String) -> Unit)? = null,
    /** Closes back to the chat once a comment was added; nil where ordinary back does that. */
    onReturnToChat: (() -> Unit)? = null,
) {
    val lines = remember(content) { SourceFileRows.lines(content) }
    val rows = remember(lines) { SourceFileRows.rows(lines) }
    val language = remember(path, serverLanguage) {
        SourceHighlightLanguage.resolve(path, serverLanguage)
    }
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val highlighter = remember { SourceHighlighter() }
    val listState = rememberLazyListState()
    val context = LocalContext.current
    var selection by remember(content) { mutableStateOf(ReviewDiffSelection()) }
    var composer by remember(content) { mutableStateOf(ReviewCommentComposer()) }
    val selectedRowIDs = remember(selection, rows) { selection.selectedRowIDs(rows) }
    val copySelection: () -> Unit = {
        val selected = selection.selectedRows(rows)
        if (selected.isNotEmpty()) {
            val text = selected.mapNotNull { it.line?.content }.joinToString("\n")
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText(path, text))
            selection = selection.clear()
        }
    }

    var tokensByLine by remember(content, language, isDark) {
        mutableStateOf<Map<Int, List<SourceHighlightRun>>>(emptyMap())
    }
    var highlightedLines by remember(content, language, isDark) {
        mutableStateOf<Set<Int>>(emptySet())
    }
    var requestedRange by remember(content, language, isDark) {
        mutableStateOf<IntRange?>(null)
    }
    var isPlainText by remember(content, language) {
        mutableStateOf(language == null)
    }

    val visibleRange by remember {
        derivedStateOf {
            val visible = listState.layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) null else visible.first().index..visible.last().index
        }
    }

    LaunchedEffect(content, language, isDark) {
        tokensByLine = emptyMap()
        highlightedLines = emptySet()
        requestedRange = null
        isPlainText = language == null
    }

    LaunchedEffect(visibleRange, content, language, isDark) {
        val range = visibleRange ?: return@LaunchedEffect
        val resolvedLanguage = language ?: return@LaunchedEffect
        if (lines.isEmpty()) return@LaunchedEffect
        val last = requestedRange
        if (last != null &&
            abs(range.first - last.first) + abs(range.last - last.last) < REREQUEST_THRESHOLD
        ) {
            return@LaunchedEffect
        }
        val windowStart = maxOf(0, range.first - HIGHLIGHT_OVERSCAN)
        val windowEnd = minOf(lines.lastIndex, range.last + HIGHLIGHT_OVERSCAN)
        var lower = windowStart
        while (lower <= windowEnd && lower in highlightedLines) lower += 1
        requestedRange = range
        if (lower > windowEnd) return@LaunchedEffect
        var upper = lower
        while (upper < windowEnd && (upper + 1) !in highlightedLines) upper += 1

        val slice = lines.subList(lower, upper + 1)
        val result = withContext(Dispatchers.Default) {
            runCatching { highlighter.highlight(slice, resolvedLanguage, isDark) }.getOrNull()
        }
        if (result == null) {
            isPlainText = true
            return@LaunchedEffect
        }
        val updatedTokens = tokensByLine.toMutableMap()
        val updatedHighlighted = highlightedLines.toMutableSet()
        result.forEachIndexed { offset, runs ->
            val lineIndex = lower + offset
            if (lineIndex in lines.indices) {
                updatedHighlighted += lineIndex
                if (runs.isNotEmpty()) updatedTokens[lineIndex] = runs
            }
        }
        tokensByLine = updatedTokens
        highlightedLines = updatedHighlighted
    }

    val textStyle = MaterialTheme.typography.bodySmall.copy(
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.onSurface,
    )
    val lineNumberStyle = MaterialTheme.typography.bodySmall.copy(
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val charWidthPx = remember(textStyle, measurer) {
        measurer.measure(
            text = AnnotatedString("0".repeat(10)),
            style = textStyle,
            maxLines = 1,
            softWrap = false,
        ).size.width / 10f
    }
    val gutterDigits = maxOf(1, lines.size.toString().length)
    val gutterWidth = with(density) { (charWidthPx * (gutterDigits + 2)).toDp() }
    val maxLineLength = lines.maxOfOrNull { it.length } ?: 1
    val estimatedWidth = gutterWidth + with(density) { (charWidthPx * (maxLineLength + 2)).toDp() }

    Column(modifier) {
        if (isPlainText) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                Text(
                    text = localizedString("Plain text").uppercase(Locale.ROOT),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (selectedRowIDs.isNotEmpty()) {
            ReviewCommentSelectionBar(
                count = selectedRowIDs.size,
                onClear = { selection = selection.clear() },
                onCopy = copySelection,
                onComment = if (onAddToPrompt != null) {
                    {
                        composer = composer.open(
                            selection.sourceCommentContext(
                                rows = rows,
                                path = path,
                                language = language,
                            ),
                        )
                    }
                } else {
                    null
                },
                modifier = Modifier.padding(bottom = 4.dp),
            )
        } else if (composer.addedCount > 0) {
            ReviewCommentStatusBar(
                addedCount = composer.addedCount,
                onReturnToChat = onReturnToChat,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val viewportWidth = maxWidth
            val contentWidth = if (wrapsLines) viewportWidth else maxOf(viewportWidth, estimatedWidth)
            val horizontalState = rememberScrollState()
            Box(
                Modifier
                    .fillMaxSize()
                    .horizontalScroll(horizontalState, enabled = !wrapsLines),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxHeight().width(contentWidth),
                ) {
                    items(lines.size) { index ->
                        val line = lines[index]
                        val runs = tokensByLine[index]
                        val annotated = remember(line, runs) {
                            buildLineText(line, runs)
                        }
                        val rowID = SourceFileRows.rowID(index)
                        val selected = rowID in selectedRowIDs
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(
                                    if (selected) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                                    } else {
                                        Color.Transparent
                                    },
                                )
                                .combinedClickable(
                                    onClick = {
                                        selection = selection.tap(rowID, SourceFileRows.fileID)
                                    },
                                    onLongClick = {
                                        selection = selection.longPress(rowID, SourceFileRows.fileID)
                                    },
                                )
                                .padding(vertical = 1.dp),
                        ) {
                            Text(
                                text = (index + 1).toString(),
                                modifier = Modifier.width(gutterWidth).padding(end = 8.dp),
                                style = lineNumberStyle,
                                textAlign = TextAlign.End,
                                maxLines = 1,
                                softWrap = false,
                            )
                            Text(
                                text = annotated,
                                modifier = Modifier.weight(1f),
                                style = textStyle,
                                maxLines = if (wrapsLines) Int.MAX_VALUE else 1,
                                softWrap = wrapsLines,
                            )
                        }
                    }
                }
            }
        }
    }
    composer.context?.let { commentContext ->
        ReviewCommentSheet(
            commentContext = commentContext,
            onAdd = { comment ->
                val added = composer.add(comment)
                composer = added.composer
                val markdown = added.markdown
                if (markdown != null) {
                    onAddToPrompt?.invoke(markdown)
                    selection = selection.clear()
                }
            },
            onDismiss = { composer = composer.discard() },
        )
    }
}

private fun buildLineText(line: String, runs: List<SourceHighlightRun>?): AnnotatedString =
    if (runs.isNullOrEmpty()) {
        AnnotatedString(line)
    } else {
        buildAnnotatedString {
            append(line)
            for (run in runs) {
                val start = run.start.coerceIn(0, line.length)
                val end = run.end.coerceIn(start, line.length)
                if (end > start) {
                    addStyle(SpanStyle(color = Color(run.color)), start, end)
                }
            }
        }
    }

/** Rows either side of the viewport tokenized along with it (iOS overscan). */
private const val HIGHLIGHT_OVERSCAN = 40

/** Moving fewer than this many rows keeps the last request (iOS threshold). */
private const val REREQUEST_THRESHOLD = 20
