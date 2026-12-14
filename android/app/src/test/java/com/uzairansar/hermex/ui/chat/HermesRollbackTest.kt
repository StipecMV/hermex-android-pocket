package com.uzairansar.hermex.ui.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `/rollback` argument parsing (iOS `HermesRollbackCommand`, #1728 / #1760): `--all` is a
 * usage error because the phone keeps the host's default, which keeps the user's hand edits.
 */
class HermesRollbackCommandTest {

    @Test
    fun `no argument and list spellings list the checkpoints`() {
        assertEquals(HermesRollbackCommand.List, HermesRollbackCommand.parse(""))
        assertEquals(HermesRollbackCommand.List, HermesRollbackCommand.parse("   "))
        assertEquals(HermesRollbackCommand.List, HermesRollbackCommand.parse("list"))
        assertEquals(HermesRollbackCommand.List, HermesRollbackCommand.parse("ls"))
        assertEquals(HermesRollbackCommand.List, HermesRollbackCommand.parse("LIST"))
    }

    @Test
    fun `list with an argument is a usage error`() {
        assertNull(HermesRollbackCommand.parse("list 1"))
        assertNull(HermesRollbackCommand.parse("ls now"))
    }

    @Test
    fun `diff needs exactly one checkpoint ref`() {
        assertEquals(HermesRollbackCommand.Diff("2"), HermesRollbackCommand.parse("diff 2"))
        assertEquals(HermesRollbackCommand.Diff("deadbeef"), HermesRollbackCommand.parse("diff deadbeef"))
        assertNull(HermesRollbackCommand.parse("diff"))
        assertNull(HermesRollbackCommand.parse("diff 1 2"))
    }

    @Test
    fun `a restore names the ref and keeps the file path as typed`() {
        // iOS test: repeated spaces in a name survive, so the path is the raw remainder.
        assertEquals(
            HermesRollbackCommand.Restore("1", "dir/my  notes.txt"),
            HermesRollbackCommand.parse("1 dir/my  notes.txt"),
        )
        assertEquals(
            HermesRollbackCommand.Restore("1", null),
            HermesRollbackCommand.parse("1"),
        )
        assertEquals(
            HermesRollbackCommand.Restore("2", "notes.txt"),
            HermesRollbackCommand.parse("2   notes.txt  "),
        )
    }

    @Test
    fun `--all is always a usage error`() {
        assertNull(HermesRollbackCommand.parse("--all"))
        assertNull(HermesRollbackCommand.parse("1 --all"))
        assertNull(HermesRollbackCommand.parse("1 notes.txt --all"))
    }
}

/**
 * `rollback.list` reply parsing and ref naming (iOS `HermesCheckpoint`, #1728): rows without
 * a hash are dropped *before* numbering, so a shown number names the checkpoint it shows.
 */
class HermesCheckpointTest {

    private fun reply(enabled: Boolean? = true, rows: List<JsonObject>): JsonObject {
        val fields = mutableMapOf<String, kotlinx.serialization.json.JsonElement>()
        enabled?.let { fields["enabled"] = JsonPrimitive(it) }
        fields["checkpoints"] = JsonArray(rows)
        fields["unknownField"] = JsonPrimitive("ignored")
        return JsonObject(fields)
    }

    private fun row(
        hash: String? = null,
        timestamp: String? = null,
        message: String? = null,
    ): JsonObject {
        val fields = mutableMapOf<String, kotlinx.serialization.json.JsonElement>()
        hash?.let { fields["hash"] = JsonPrimitive(it) }
        timestamp?.let { fields["timestamp"] = JsonPrimitive(it) }
        message?.let { fields["message"] = JsonPrimitive(it) }
        return JsonObject(fields)
    }

    @Test
    fun `the list numbers after hashless rows are dropped`() {
        val listed = HermesCheckpoint.list(
            reply(
                rows = listOf(
                    row(message = "no hash"),
                    row(hash = "abcdef0123456789", message = "before write_file"),
                ),
            ),
        ).orEmpty()
        assertEquals(1, listed.size)
        val shown = listed.single()
        assertEquals(1, shown.number)
        assertEquals("abcdef0123456789", shown.hash)
        assertEquals("abcdef01", shown.shortHash)
        // The number the list showed is the one the restore resolves.
        assertEquals(shown, HermesCheckpoint.named("1", listed))
    }

    @Test
    fun `disabled checkpoints read as none`() {
        assertNull(HermesCheckpoint.list(reply(enabled = false, rows = listOf(row(hash = "abcdef0123")))))
        assertNull(HermesCheckpoint.list(reply(enabled = null, rows = listOf(row(hash = "abcdef0123")))))
        assertNull(
            HermesCheckpoint.list(
                JsonObject(mapOf("checkpoints" to JsonArray(emptyList()))),
            ),
        )
    }

    @Test
    fun `numbering is 1-based in host order`() {
        val listed = HermesCheckpoint.list(
            reply(
                rows = listOf(
                    row(hash = "515ded2d65922df21f6886151cb0070c3e13eb7d", timestamp = "2026-11-16T22:12:22+00:00", message = "before write_file"),
                    row(hash = "f76d6da0d996b05ada1e8e40a20788064402fc55", timestamp = "2026-11-16T22:12:21+00:00", message = "before write_file"),
                ),
            ),
        ).orEmpty()
        assertEquals(listOf(1, 2), listed.map { it.number })
        assertEquals("515ded2d", listed[0].shortHash)
        assertEquals("2026-11-16T22:12:22+00:00", listed[0].timestamp)
    }

    @Test
    fun `a ref names by list number or unique hash prefix`() {
        val listed = HermesCheckpoint.list(
            reply(
                rows = listOf(
                    row(hash = "515ded2d65922df21f6886151cb0070c3e13eb7d"),
                    row(hash = "f76d6da0d996b05ada1e8e40a20788064402fc55"),
                ),
            ),
        ).orEmpty()
        assertEquals("515ded2d65922df21f6886151cb0070c3e13eb7d", HermesCheckpoint.named("1", listed)?.hash)
        assertEquals("f76d6da0d996b05ada1e8e40a20788064402fc55", HermesCheckpoint.named("2", listed)?.hash)
        assertEquals("515ded2d65922df21f6886151cb0070c3e13eb7d", HermesCheckpoint.named("515d", listed)?.hash)
        assertEquals("f76d6da0d996b05ada1e8e40a20788064402fc55", HermesCheckpoint.named("F76D", listed)?.hash)
        // iOS `named`: a leading zero is not a number, and 3 chars is too short a prefix.
        assertNull(HermesCheckpoint.named("01", listed))
        assertNull(HermesCheckpoint.named("515", listed))
        // Out of range, empty and ambiguous refs name nothing.
        assertNull(HermesCheckpoint.named("9", listed))
        assertNull(HermesCheckpoint.named("", listed))
        assertNull(HermesCheckpoint.named("0", listed))
    }

    @Test
    fun `an ambiguous hash prefix names nothing`() {
        val listed = HermesCheckpoint.list(
            reply(
                rows = listOf(
                    row(hash = "abcd1111111111111111"),
                    row(hash = "abcd2222222222222222"),
                ),
            ),
        ).orEmpty()
        assertNull(HermesCheckpoint.named("abcd", listed))
        assertEquals("abcd1111111111111111", HermesCheckpoint.named("abcd1", listed)?.hash)
    }

    @Test
    fun `a reply without checkpoints decodes to an empty list when enabled`() {
        assertEquals(emptyList<HermesCheckpoint>(), HermesCheckpoint.list(reply(rows = emptyList())))
    }
}

/** `rollback.restore` reply parsing (iOS `HermesRollbackOutcome`, #1728). */
class HermesRollbackOutcomeTest {

    @Test
    fun `a whole-tree restore that rewound reads its counts`() {
        val outcome = HermesRollbackOutcome.fromReply(
            JsonObject(
                mapOf(
                    "success" to JsonPrimitive(true),
                    "restored_to" to JsonPrimitive("86a4811f"),
                    "restored_files" to JsonArray(listOf(JsonPrimitive("other.txt"))),
                    "skipped_user_edits" to JsonArray(listOf(JsonPrimitive("notes.txt"))),
                    "history_removed" to JsonPrimitive(4),
                ),
            ),
        )
        assertTrue(outcome.success)
        assertNull(outcome.error)
        assertEquals(listOf("other.txt"), outcome.restoredFiles)
        assertEquals(listOf("notes.txt"), outcome.skippedUserEdits)
        assertEquals(4, outcome.historyRemoved)
    }

    @Test
    fun `a refusal is data, not an exception`() {
        val outcome = HermesRollbackOutcome.fromReply(
            JsonObject(
                mapOf(
                    "success" to JsonPrimitive(false),
                    "error" to JsonPrimitive("Checkpoint 'deadbeef' not found"),
                ),
            ),
        )
        assertEquals(false, outcome.success)
        assertEquals("Checkpoint 'deadbeef' not found", outcome.error)
        assertEquals(0, outcome.historyRemoved)
    }

    @Test
    fun `a blank error stays null and a null lists field reads empty`() {
        val outcome = HermesRollbackOutcome.fromReply(
            JsonObject(
                mapOf(
                    "success" to JsonPrimitive(false),
                    "error" to JsonPrimitive("   "),
                    "restored_files" to JsonNull,
                ),
            ),
        )
        assertNull(outcome.error)
        assertTrue(outcome.restoredFiles.isEmpty())
        assertTrue(outcome.skippedUserEdits.isEmpty())
    }
}

/** The `/rollback` refusal → copy mapping (iOS `hermesRollbackFailure`, #1728). */
class HermesRollbackFailureTest {

    @Test
    fun `a busy host asks to wait`() {
        assertEquals(
            "Wait for the current reply to finish.",
            HermesRollbackFailure.message(code = 4009, reason = null, detail = null),
        )
        assertEquals(
            "Wait for the current reply to finish.",
            HermesRollbackFailure.message(code = 4001, reason = "session_busy", detail = null),
        )
    }

    @Test
    fun `a gone runtime asks to reconnect`() {
        for (reason in listOf("session not found", "not_found", "runtime_retired")) {
            assertEquals(
                "Reconnect to the server to run /rollback.",
                HermesRollbackFailure.message(code = 4001, reason = reason, detail = null),
            )
        }
    }

    @Test
    fun `any other refusal shows the host reason`() {
        assertEquals(
            "unsupported_terminal_backend",
            HermesRollbackFailure.message(code = 4001, reason = "unsupported_terminal_backend", detail = null),
        )
        assertEquals(
            "host words",
            HermesRollbackFailure.message(code = 4999, reason = "whatever", detail = "host words"),
        )
    }

    @Test
    fun `no answer at all asks to check before running again`() {
        assertEquals(
            "Hermes did not confirm /rollback. Check before running it again.",
            HermesRollbackFailure.message(code = null, reason = null, detail = null),
        )
    }
}
