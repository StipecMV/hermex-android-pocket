package com.uzairansar.hermex.ui.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The workspace picker's folder suggestions on a Hermes host (#651): iOS
 * `HermesFolderCompletion` (`HermesProjects.swift:33-87`) — an absolute typed folder asks
 * `complete.path` and keeps the typed prefix, only `meta == "dir"` rows are kept, hidden entries
 * only when the typed name starts with `.`, and the default choices put the current folder
 * first and de-duplicate the project folders.
 */
class HermesFolderCompletionTest {

    @Test
    fun anAbsoluteFolderOrHomePathIsCompletedOtherTextIsNot() {
        assertTrue(HermesFolderCompletion.completes("/home/hp-z6-workstation/"))
        assertTrue(HermesFolderCompletion.completes("~/"))
        assertTrue(HermesFolderCompletion.completes(" /tmp/x"))

        assertFalse(HermesFolderCompletion.completes(""))
        assertFalse(HermesFolderCompletion.completes("workspace"))
        assertFalse(HermesFolderCompletion.completes("./rel"))
        assertFalse(HermesFolderCompletion.completes("/tmp/a\nb"))
    }

    @Test
    fun suggestionsKeepTheTypedPrefixAndOnlyDirectories() {
        val reply = Json.parseToJsonElement(
            """
            {"items":[
              {"text":"workspace/","display":"workspace/","meta":"dir"},
              {"text":"notes.txt","display":"notes.txt","meta":""},
              {"text":"deep/nested/","display":"deep/nested/","meta":"dir"},
              {"text":".hidden/","display":".hidden/","meta":"dir"}
            ]}
            """.trimIndent(),
        ).jsonObject

        assertEquals(
            listOf("/home/hp-z6-workstation/workspace/"),
            HermesFolderCompletion.suggestions(reply, "/home/hp-z6-workstation/"),
        )
    }

    @Test
    fun aHiddenDirectoryIsOfferedOnlyWhenTheTypedNameStartsWithADot() {
        val reply = Json.parseToJsonElement(
            """{"items":[{"text":".config/","display":".config/","meta":"dir"},{"text":"code/","display":"code/","meta":"dir"}]}""",
        ).jsonObject

        assertEquals(
            "a typed dot name keeps hidden folders beside the visible ones (the host filters by the typed prefix)",
            listOf("/home/hp-z6-workstation/.config/", "/home/hp-z6-workstation/code/"),
            HermesFolderCompletion.suggestions(reply, "/home/hp-z6-workstation/."),
        )
        assertEquals(
            listOf("/home/hp-z6-workstation/code/"),
            HermesFolderCompletion.suggestions(reply, "/home/hp-z6-workstation/c"),
        )
    }

    @Test
    fun aHostRowWhoseTextLacksTheDisplayFallsBackToTextAndTrailingSlashesCollapse() {
        val reply = Json.parseToJsonElement(
            """{"items":[{"text":"code/","meta":"dir"},{"text":"","display":"","meta":"dir"}]}""",
        ).jsonObject

        assertEquals(listOf("~/code/"), HermesFolderCompletion.suggestions(reply, "~/"))
    }

    @Test
    fun aReplyWithoutItemsOrWordWithoutASlashIsEmpty() {
        assertEquals(
            emptyList<String>(),
            HermesFolderCompletion.suggestions(Json.parseToJsonElement("""{}""").jsonObject, "/tmp/"),
        )
        assertEquals(
            emptyList<String>(),
            HermesFolderCompletion.suggestions(
                Json.parseToJsonElement("""{"items":[{"text":"x/","meta":"dir"}]}""").jsonObject,
                "relative",
            ),
        )
    }

    @Test
    fun choicesPutTheCurrentFolderFirstAndDropBlanksAndDuplicates() {
        val choices = HermesFolderCompletion.choices(
            current = "/home/hp-z6-workstation",
            roots = listOf("/home/hp-z6-workstation/workspace", " ", null, "/home/hp-z6-workstation", "/tmp"),
        )

        assertEquals(
            listOf("/home/hp-z6-workstation", "/home/hp-z6-workstation/workspace", "/tmp"),
            choices,
        )
        assertEquals(listOf("/tmp"), HermesFolderCompletion.choices(current = null, roots = listOf("/tmp", "/tmp")))
    }
}
