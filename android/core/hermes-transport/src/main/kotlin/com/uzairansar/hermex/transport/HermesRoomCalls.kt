package com.uzairansar.hermex.transport

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The twelve `groups.*` calls a room takes, shaped exactly like `HermesCall.params(hostVersion:)`
 * (`HermesCall.swift:298-317`, names at `:587-598`, params at `:835-846`) in Hermex iOS 2.2.0.
 *
 * These are reads, participation and lifecycle — never peer administration. Every key below
 * appears in `HermesCall.swift`; nothing is invented. A request this app must never send is
 * refused here ([require] in each builder) at the same points iOS throws
 * `BotFailure.unsupported` from `HermesCall.isValid`.
 */
object HermesRoomCalls {
    /** `HermesCall.roomPageSize`: `groups.list` pages by 500 rooms (`HermesCall.swift:21`). */
    const val ROOM_PAGE_SIZE = 500

    /** The hard cap on one `groups.log` page, whatever `max_log_limit` says. */
    const val LOG_WINDOW_LIMIT = 200

    /** The method names the capability gate requires before any room is offered. */
    val REQUIRED_METHODS = setOf("groups.list", "groups.state", "groups.log")

    /**
     * The member and execution generation a canonical host fences one room task by (#1605)
     * (iOS `HermesCall.RoomAttempt`). `memberID` is echoed back as the host named it, which isn't
     * always one member id: a stalled preparation's Retry names every member it couldn't wake
     * (`"chief, coder"`).
     */
    data class RoomAttempt(
        val memberId: String,
        val executionGeneration: Int,
    ) {
        val isAdmissible: Boolean get() = memberId.isNotEmpty() && executionGeneration > 0

        fun params(): JsonObject = buildJsonObject {
            put("member_id", memberId)
            put("execution_generation", executionGeneration)
        }
    }

    /** One member of a `groups.create` (`HermesCall.RoomMember`). */
    data class RoomMember(
        val memberId: String,
        val profile: String,
        val handle: String,
        val displayName: String? = null,
    ) {
        fun json(): JsonObject = buildJsonObject {
            put("member_id", memberId)
            put("profile", profile)
            put("handle", handle)
            if (displayName != null) put("display_name", displayName)
        }
    }

    /** One immutable create attempt (`HermesCall.RoomCreation`). */
    data class RoomCreation(
        val roomId: String,
        val name: String,
        val members: List<RoomMember>,
    ) {
        /**
         * Two to six members, each a Profile addressed by its own name (`default` may answer to
         * `hermes`), with no duplicate id, Profile or handle and no handle that collides with
         * `all` or `everyone` (`HermesCall.swift:1056-1071`).
         */
        val isAdmissible: Boolean
            get() {
                if (!RoomRpc.validId(roomId) || !RoomRpc.validName(name)) return false
                if (members.size !in 2..6) return false
                val ids = mutableSetOf<String>()
                val profiles = mutableSetOf<String>()
                val handles = mutableSetOf("all", "everyone")
                return members.all { member ->
                    RoomRpc.validId(member.memberId) && RoomRpc.validId(member.profile) &&
                        RoomRpc.validId(member.handle) &&
                        ids.add(member.memberId.lowercase()) &&
                        profiles.add(member.profile.lowercase()) &&
                        handles.add(member.handle.lowercase()) &&
                        member.memberId == member.profile &&
                        (member.handle == member.profile ||
                            (member.profile == "default" && member.handle == "hermes")) &&
                        (member.displayName?.let { it.codePointCount(0, it.length) } ?: 0) <= 200
                }
            }
    }

    /** `groups.capabilities`: no params (`HermesCall.swift:719` reads `[:]`). */
    fun capabilitiesRequest(): HermesHostRequest =
        HermesHostRequest(HermesMethod.GroupsCapabilities, JsonObject(emptyMap()))

    /** `groups.list`: `{limit: 500, offset}`, and a negative offset is never sent. */
    fun listRequest(offset: Int): HermesHostRequest {
        require(offset >= 0) { "groups.list needs a non-negative offset: $offset" }
        return HermesHostRequest(
            HermesMethod.GroupsList,
            buildJsonObject {
                put("limit", ROOM_PAGE_SIZE)
                put("offset", offset)
            },
        )
    }

    /** `groups.state`: `{room_id}`. */
    fun stateRequest(roomId: String): HermesHostRequest {
        require(RoomRpc.validId(roomId)) { "groups.state needs a valid room id: $roomId" }
        return HermesHostRequest(HermesMethod.GroupsState, roomId(roomId))
    }

    /**
     * `groups.log`: `{room_id, since_seq, limit}`. A limit outside `1..500` is never sent, which is
     * the same range `HermesCall.swift:979-980` admits.
     */
    fun logRequest(roomId: String, sinceSeq: Int, limit: Int): HermesHostRequest {
        require(RoomRpc.validId(roomId)) { "groups.log needs a valid room id: $roomId" }
        require(sinceSeq >= 0) { "groups.log needs a non-negative since_seq: $sinceSeq" }
        require(limit in 1..ROOM_PAGE_SIZE) { "groups.log limit out of range: $limit" }
        return HermesHostRequest(
            HermesMethod.GroupsLog,
            buildJsonObject {
                put("room_id", roomId)
                put("since_seq", sinceSeq)
                put("limit", limit)
            },
        )
    }

    /** `groups.send`: `{room_id, event_id, payload: {text, thread_id}}`. */
    fun sendRequest(roomId: String, eventId: String, text: String, threadId: String): HermesHostRequest {
        require(RoomRpc.validId(roomId) && RoomRpc.validId(eventId) && RoomRpc.validId(threadId)) {
            "groups.send needs valid room, event and thread ids"
        }
        require(RoomRpc.validText(text)) { "groups.send needs non-empty text no larger than 64 KiB" }
        return HermesHostRequest(
            HermesMethod.GroupsSend,
            buildJsonObject {
                put("room_id", roomId)
                put("event_id", eventId)
                put(
                    "payload",
                    buildJsonObject {
                        put("text", text)
                        put("thread_id", threadId)
                    },
                )
            },
        )
    }

    /** `groups.stop`: `{room_id, cancel_id}`. */
    fun stopRequest(roomId: String, cancelId: String): HermesHostRequest {
        require(RoomRpc.validId(roomId) && RoomRpc.validId(cancelId)) {
            "groups.stop needs valid room and cancel ids"
        }
        return HermesHostRequest(
            HermesMethod.GroupsStop,
            buildJsonObject {
                put("room_id", roomId)
                put("cancel_id", cancelId)
            },
        )
    }

    /**
     * `groups.approve`: `{room_id, member_id, task_id, execution_generation, request_id, choice}`.
     * A room offers only `once` and `deny`; any other choice is refused before the frame is built.
     */
    fun approveRequest(
        roomId: String,
        memberId: String,
        taskId: String,
        executionGeneration: Int,
        requestId: String,
        choice: String,
    ): HermesHostRequest {
        require(
            RoomRpc.validId(roomId) && RoomRpc.validId(memberId) && RoomRpc.validId(taskId) &&
                RoomRpc.validId(requestId),
        ) { "groups.approve needs valid room, member, task and request ids" }
        require(executionGeneration > 0) { "groups.approve needs a positive generation" }
        require(choice == CHOICE_ONCE || choice == CHOICE_DENY) { "a room offers only once or deny: $choice" }
        return HermesHostRequest(
            HermesMethod.GroupsApprove,
            buildJsonObject {
                put("room_id", roomId)
                put("member_id", memberId)
                put("task_id", taskId)
                put("execution_generation", executionGeneration)
                put("request_id", requestId)
                put("choice", choice)
            },
        )
    }

    /**
     * `groups.retry`: `{room_id, task_id}`. The dashboard takes room and task only; a canonical
     * host's fence is [RoomAttempt], which iOS names but does not send for a retry
     * (`HermesCall.swift:842`).
     */
    fun retryRequest(roomId: String, taskId: String, attempt: RoomAttempt? = null): HermesHostRequest {
        require(RoomRpc.validId(roomId) && RoomRpc.validId(taskId)) {
            "groups.retry needs valid room and task ids"
        }
        require(attempt == null || attempt.isAdmissible) { "an inadmissible retry fence: $attempt" }
        return HermesHostRequest(
            HermesMethod.GroupsRetry,
            buildJsonObject {
                put("room_id", roomId)
                put("task_id", taskId)
            },
        )
    }

    /** `groups.discard`: `{room_id, task_id}` merged with the attempt fence (`{member_id, execution_generation}`). */
    fun discardRequest(roomId: String, taskId: String, attempt: RoomAttempt): HermesHostRequest {
        require(RoomRpc.validId(roomId) && RoomRpc.validId(taskId)) {
            "groups.discard needs valid room and task ids"
        }
        require(attempt.isAdmissible) { "a discard without an admissible fence: $attempt" }
        return HermesHostRequest(
            HermesMethod.GroupsDiscard,
            JsonObject(
                buildJsonObject {
                    put("room_id", roomId)
                    put("task_id", taskId)
                } + attempt.params(),
            ),
        )
    }

    /** `groups.create`: `{room_id, name, members}`, refused unless [RoomCreation.isAdmissible]. */
    fun createRequest(creation: RoomCreation): HermesHostRequest {
        require(creation.isAdmissible) { "a groups.create this app must never send: $creation" }
        return HermesHostRequest(
            HermesMethod.GroupsCreate,
            buildJsonObject {
                put("room_id", creation.roomId)
                put("name", creation.name)
                put(
                    "members",
                    buildJsonArray {
                        creation.members.forEach { add(it.json()) }
                    },
                )
            },
        )
    }

    /** `groups.rename`: `{room_id, event_id, name}`. */
    fun renameRequest(roomId: String, eventId: String, name: String): HermesHostRequest {
        require(RoomRpc.validId(roomId) && RoomRpc.validId(eventId)) {
            "groups.rename needs valid room and event ids"
        }
        require(RoomRpc.validName(name)) { "groups.rename needs a non-blank name of at most 200 characters" }
        return HermesHostRequest(
            HermesMethod.GroupsRename,
            buildJsonObject {
                put("room_id", roomId)
                put("event_id", eventId)
                put("name", name)
            },
        )
    }

    /** `groups.disband`: `{room_id}`. */
    fun disbandRequest(roomId: String): HermesHostRequest {
        require(RoomRpc.validId(roomId)) { "groups.disband needs a valid room id: $roomId" }
        return HermesHostRequest(HermesMethod.GroupsDisband, roomId(roomId))
    }

    private fun roomId(roomId: String): JsonObject = buildJsonObject { put("room_id", roomId) }

    /** The two choices a room approval answers with (`BotRoomAction.call`). */
    const val CHOICE_ONCE = "once"
    const val CHOICE_DENY = "deny"
}

/**
 * The room identifier, text and name rules shared by the transport and the room models
 * (iOS `BotRoomRPC`, `BotGroupRoom.swift:189-199`).
 */
object RoomRpc {
    /**
     * `\A[A-Za-z0-9][A-Za-z0-9._:-]{0,127}\z`: an ASCII start, then up to 127 of the room
     * vocabulary's own characters.
     */
    private val ID_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$")

    fun validId(id: String): Boolean = ID_PATTERN.matches(id)

    /** Non-blank and at most 64 KiB of UTF-8. */
    fun validText(text: String): Boolean = text.isNotBlank() && text.toByteArray(Charsets.UTF_8).size <= 64 * 1024

    /** Non-blank and at most 200 Unicode scalars. */
    fun validName(name: String): Boolean = name.isNotBlank() && name.codePointCount(0, name.length) <= 200
}
