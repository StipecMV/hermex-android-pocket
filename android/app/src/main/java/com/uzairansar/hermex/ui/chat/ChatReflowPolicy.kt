package com.uzairansar.hermex.ui.chat

/** One visible transcript row, in the list's own pixels (offset from the viewport start). */
internal data class ChatReflowRow(val index: Int, val offset: Float, val size: Float)

/** The reader's place: a row and the share of its height above the reading line. */
internal data class ChatReflowAnchor(val itemIndex: Int, val fractionWithinRow: Float)

/**
 * iOS `da70c38d` (#1514/#415), `ChatScrollPolicy.reflowAnchor` / `reflowReadingLineY`: the reader's
 * place in a row, kept through a rewrap (rotation, a narrower window, a text-size change) that
 * moves every row under the reader.
 *
 * Compose's `LazyColumn` already keeps the first visible row and its pixel offset across a rewrap
 * (UIKit kept the raw `contentOffset` and drifted viewports); these rules add iOS's "same share of
 * the row" semantics: the reading line is the top of the visible content under the header, a line
 * in the gap after a row anchors that row's end, and the top stays the top.
 */
internal object ChatReflowPolicy {
    /** The row under [readingLinePx] and how far into it the line sits; nil at the top. */
    fun anchor(readingLinePx: Float, isAtTop: Boolean, rows: List<ChatReflowRow>): ChatReflowAnchor? {
        if (isAtTop) return null
        val row = rows
            .filter { it.size > 0f && it.offset <= readingLinePx }
            .maxByOrNull { it.offset }
            ?: return null
        val fraction = ((readingLinePx - row.offset) / row.size).coerceIn(0f, 1f)
        return ChatReflowAnchor(itemIndex = row.index, fractionWithinRow = fraction)
    }

    /**
     * The raw scroll — positive forward, [LazyListState.dispatchRawDelta]'s sign — that puts the
     * anchor's row back with the same share of it above the reading line, now that the row has
     * its new [row] frame. Zero when the row already sits there.
     */
    fun deltaPx(anchor: ChatReflowAnchor, row: ChatReflowRow, readingLinePx: Float): Float {
        val wantedOffset = readingLinePx - anchor.fractionWithinRow * row.size
        return row.offset - wantedOffset
    }
}

/**
 * Remembers the layout a transcript was measured in (its viewport width and font scale) and the
 * rows it showed, so the first layout of a rewrap can restore the reader's place — the analogue of
 * iOS `ChatScrollPositionController`'s old-layout frames (`rowFrameChanged`, #1414).
 */
internal class ChatReflowHold {
    private var layout: Pair<Int, Float>? = null
    private var rows: List<ChatReflowRow> = emptyList()

    /**
     * Records one measured layout. Returns the anchor to restore when this layout is the first of
     * a rewrap (a new width or font scale) and the reader was reading — not following the latest
     * content, not dragging, not at the top; otherwise null and nothing is moved.
     */
    fun onLayout(
        width: Int,
        fontScale: Float,
        rows: List<ChatReflowRow>,
        readingLinePx: Float,
        isAtTop: Boolean,
        isFollowing: Boolean,
        isDragged: Boolean,
    ): ChatReflowAnchor? {
        val signature = width to fontScale
        val previous = layout
        var anchor: ChatReflowAnchor? = null
        if (previous != null && previous != signature && !isFollowing && !isDragged) {
            anchor = ChatReflowPolicy.anchor(readingLinePx, isAtTop, this.rows)
        }
        layout = signature
        this.rows = rows
        return anchor
    }
}
