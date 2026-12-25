package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.ui.bots.HermesChatPolicy

/**
 * Which history actions the message action sheet offers (iOS `ChatMessageActions.swift`,
 * #641): Regenerate, Edit and Fork belong to a normal Session chat only. A Bot Chat keeps the
 * bot's one canonical conversation, so it offers Copy/Listen/Select Text only.
 */
data class MessageActionRows(
    val regenerate: Boolean,
    val edit: Boolean,
    val fork: Boolean,
)

object MessageActionPolicy {
    fun rows(policy: HermesChatPolicy): MessageActionRows = MessageActionRows(
        regenerate = policy.offersHistoryActions,
        edit = policy.offersHistoryActions,
        fork = policy.offersHistoryActions,
    )
}
