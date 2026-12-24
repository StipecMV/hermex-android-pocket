package com.uzairansar.hermex.ui.bots

/**
 * One action offered by a bot message's long-press menu, as iOS `ChatMessageActionItem` carries
 * it for `BotMessageActions.items(copyText:isHapticsEnabled:copy:)` (`BotMessageActions.swift`).
 */
enum class BotMessageActionKind {
    Reply,
    Copy,
}

data class BotMessageAction(
    val kind: BotMessageActionKind,
    /** The English title passed through `localizedString` at the draw site. */
    val title: String,
    /** iOS's SF Symbol name; the Compose layer maps it to its own glyph. */
    val symbol: String,
)

/**
 * The room message actions (iOS `BotRoomView.swift:315-318`): Reply when the reader can reply,
 * then `BotMessageActions.items` — a Copy row for every message whose text is not blank.
 *
 * iOS guards Copy on the trimmed text being non-empty (`BotMessageActions.swift:11`), so a
 * whitespace-only or empty message gets no menu at all unless Reply is offered.
 */
object BotMessageActions {
    const val REPLY_TITLE = "Reply"
    const val COPY_TITLE = "Copy"
    const val REPLY_SYMBOL = "arrowshape.turn.up.left"
    const val COPY_SYMBOL = "doc.on.doc"

    /** The copy-only list iOS `BotMessageActions.items` returns. */
    fun copyItems(copyText: String?): List<BotMessageAction> {
        if (copyText == null || copyText.trim().isEmpty()) return emptyList()
        return listOf(BotMessageAction(BotMessageActionKind.Copy, COPY_TITLE, COPY_SYMBOL))
    }

    /** The room message menu: Reply first (when offered), then the copy actions. */
    fun items(copyText: String?, offersReply: Boolean): List<BotMessageAction> = buildList {
        if (offersReply) add(BotMessageAction(BotMessageActionKind.Reply, REPLY_TITLE, REPLY_SYMBOL))
        addAll(copyItems(copyText))
    }
}
