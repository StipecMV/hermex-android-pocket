package com.uzairansar.hermex.ui.workspace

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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.ui.localization.localizedString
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
@Composable
internal fun SourceFileReader(
    content: String,
    path: String,
    serverLanguage: String?,
    wrapsLines: Boolean,
    modifier: Modifier = Modifier,
) {
    val lines = remember(content) { SourceFileRows.lines(content) }
    val language = remember(path, serverLanguage) {
        SourceHighlightLanguage.resolve(path, serverLanguage)
    }
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val highlighter = remember { SourceHighlighter() }
    val listState = rememberLazyListState()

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
                        Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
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
