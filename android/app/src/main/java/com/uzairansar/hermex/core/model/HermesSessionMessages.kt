package com.uzairansar.hermex.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** iOS `HermesREST.transcriptPageSize`: one page of a Hermes host transcript. */
const val HERMES_TRANSCRIPT_PAGE_SIZE = 100

/**
 * One page of a Hermes host's stored transcript, `GET /api/sessions/{key}/messages?profile=&order=
 * latest|oldest&limit=&offset=&include_compacted=&before_cursor=` (iOS
 * `HermesREST.sessionMessages`, `HermesREST.swift:253-267`).
 *
 * Every field is optional and unknown fields are ignored: the host may add or drop fields and the
 * transcript still renders what it can.
 */
@Serializable
data class HermesSessionMessagePage(
    @SerialName("session_id") val sessionId: String? = null,
    val profile: String? = null,
    val messages: List<ChatMessage>? = null,
    val pagination: HermesMessagePagination? = null,
)

@Serializable
data class HermesMessagePagination(
    val limit: Int? = null,
    val offset: Int? = null,
    val order: String? = null,
    val returned: Int? = null,
    @SerialName("has_more") val hasMore: Boolean? = null,
    @SerialName("next_cursor") val nextCursor: String? = null,
)
