package com.uzairansar.hermex.ui.chat

/**
 * A turn may carry text, attachments, or both (iOS 8f2044c4 / #407).
 *
 * Before this, every send gate required non-blank draft text, so an attachment
 * staged without a caption could never be sent even though the server accepts it.
 */
object ComposerSendAvailabilityPolicy {
    fun hasSendableContent(draft: String, attachmentCount: Int, quoteCount: Int = 0): Boolean =
        draft.isNotBlank() || attachmentCount > 0 || quoteCount > 0
}
