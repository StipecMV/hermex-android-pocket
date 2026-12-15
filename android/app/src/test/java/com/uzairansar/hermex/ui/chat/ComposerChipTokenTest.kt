package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Port of iOS `ComposerChipTokenizerTests` (`HermesMobileTests/ComposerChipTests.swift`, v2.2.0):
 * skill and `@file` tokenization, trailing-space preservation, candidate scan, spoken and serialized
 * forms.
 */
class ComposerChipTokenTest {
    private val catalog = ComposerChipCatalog(
        skills = listOf(
            SlashSkillSuggestion(name = "ask-matt", slug = "ask-matt"),
            SlashSkillSuggestion(name = "babysit-pr", slug = "babysit-pr"),
        ),
    )

    private val fileCatalog = ComposerChipCatalog(
        skills = listOf(SlashSkillSuggestion(name = "ask-matt", slug = "ask-matt")),
        filePaths = setOf("src/Chat/ChatView.swift", "README.md"),
    )

    @Test
    fun referenceFollowedByASpaceBecomesAChip() {
        val tokens = ComposerChipTokenizer.tokens("/ask-matt what now", catalog)

        assertEquals(1, tokens.size)
        assertEquals(0, tokens.first().rangeStart)
        assertEquals(9, tokens.first().rangeEnd)
        assertEquals("/ask-matt", tokens.first().source)
        assertEquals("ask-matt", tokens.first().label)
        assertEquals(ComposerChipKind.Skill, tokens.first().kind)
    }

    @Test
    fun halfTypedReferenceStaysPlainText() {
        assertTrue(ComposerChipTokenizer.tokens("/ask-ma", catalog).isEmpty())
        assertTrue(ComposerChipTokenizer.tokens("/ask-matt", catalog).isEmpty())
    }

    @Test
    fun unknownSlugStaysPlainText() {
        assertTrue(ComposerChipTokenizer.tokens("/unknown-skill hello", catalog).isEmpty())
    }

    @Test
    fun builtInCommandIsNeverAChip() {
        val builtInCatalog = ComposerChipCatalog(
            skills = listOf(SlashSkillSuggestion(name = "model", slug = "model")),
        )

        assertTrue(ComposerChipTokenizer.tokens("/model gpt-5 ", builtInCatalog).isEmpty())
    }

    @Test
    fun referenceGluedToPrecedingTextIsNotAChip() {
        assertTrue(ComposerChipTokenizer.tokens("docs/ask-matt now", catalog).isEmpty())
        assertTrue(ComposerChipTokenizer.tokens("~/proj/ask-matt now", catalog).isEmpty())
    }

    @Test
    fun findsEveryReferenceInTheDraft() {
        val tokens = ComposerChipTokenizer.tokens("run /ask-matt then /babysit-pr please", catalog)

        assertEquals(listOf("/ask-matt", "/babysit-pr"), tokens.map { it.source })
        assertEquals(4, tokens.first().rangeStart)
        assertEquals(13, tokens.first().rangeEnd)
        assertEquals(19, tokens.last().rangeStart)
        assertEquals(30, tokens.last().rangeEnd)
    }

    @Test
    fun newlineClosesAReference() {
        val tokens = ComposerChipTokenizer.tokens("/ask-matt\nwhat now", catalog)

        assertEquals(listOf("/ask-matt"), tokens.map { it.source })
    }

    @Test
    fun trailingChipSurvivesDeletingTheSpaceAfterIt() {
        val confirmed = ComposerChipTokenizer.tokens("/ask-matt ", catalog)
        assertEquals(listOf("/ask-matt"), confirmed.map { it.source })

        val afterBackspace = ComposerChipTokenizer.tokens(
            inDraft = "/ask-matt",
            catalog = catalog,
            preservingTrailing = confirmed,
        )
        assertEquals(listOf("/ask-matt"), afterBackspace.map { it.source })
    }

    @Test
    fun preservationOnlyAppliesToTheEndOfTheDraft() {
        val confirmed = listOf(
            ComposerChipToken(
                rangeStart = 0,
                rangeEnd = 9,
                source = "/ask-matt",
                label = "ask-matt",
                kind = ComposerChipKind.Skill,
            ),
        )

        val tokens = ComposerChipTokenizer.tokens(
            inDraft = "/ask-mattress",
            catalog = catalog,
            preservingTrailing = confirmed,
        )
        assertTrue(tokens.isEmpty())
    }

    @Test
    fun fileReferenceCandidatesSkipTheOneStillBeingTyped() {
        assertEquals(
            listOf("a/b.md", "c.md"),
            ComposerChipTokenizer.fileReferenceCandidates("read @a/b.md and @c.md now"),
        )
        assertEquals(emptyList<String>(), ComposerChipTokenizer.fileReferenceCandidates("read @a/b"))
        assertEquals(
            listOf("a/b"),
            ComposerChipTokenizer.fileReferenceCandidates("read @a/b", isComplete = true),
        )
    }

    @Test
    fun fileReferenceCandidatesIgnoreAnEmailAddressAndRepeats() {
        assertEquals(emptyList<String>(), ComposerChipTokenizer.fileReferenceCandidates("me@example.com now"))
        assertEquals(
            listOf("a.md"),
            ComposerChipTokenizer.fileReferenceCandidates("@a.md and @a.md again"),
        )
    }

    @Test
    fun mayContainReferenceSpotsACandidateWithoutTheCatalog() {
        assertTrue(ComposerChipTokenizer.mayContainReference("/ask-matt hello"))
        assertTrue(ComposerChipTokenizer.mayContainReference("please run /x"))
        assertTrue(ComposerChipTokenizer.mayContainReference("open @src/main.swift"))
        assertTrue(!ComposerChipTokenizer.mayContainReference("no references here"))
        assertTrue(!ComposerChipTokenizer.mayContainReference("docs/ask-matt"))
        assertTrue(!ComposerChipTokenizer.mayContainReference("mail me at me@example.com"))
        assertTrue(!ComposerChipTokenizer.mayContainReference(""))
    }

    @Test
    fun fileReferenceInTheCatalogBecomesAChipLabelledByItsFilename() {
        val tokens = ComposerChipTokenizer.tokens("read @src/Chat/ChatView.swift now", fileCatalog)

        assertEquals(listOf("@src/Chat/ChatView.swift"), tokens.map { it.source })
        assertEquals("ChatView.swift", tokens.first().label)
        assertEquals(ComposerChipKind.File, tokens.first().kind)
        assertEquals("src/Chat/ChatView.swift", tokens.first().filePath)
        assertEquals(5, tokens.first().rangeStart)
        assertEquals(29, tokens.first().rangeEnd)
    }

    @Test
    fun filePathOutsideTheCatalogStaysPlainText() {
        assertTrue(ComposerChipTokenizer.tokens("@src/Other.swift now", fileCatalog).isEmpty())
        assertTrue(ComposerChipTokenizer.tokens("@README.md here", ComposerChipCatalog.empty).isEmpty())
    }

    @Test
    fun anEmailAddressIsNeverAFileChip() {
        val catalogWithEmail = ComposerChipCatalog(skills = emptyList(), filePaths = setOf("example.com"))

        assertTrue(ComposerChipTokenizer.tokens("mail me@example.com now", catalogWithEmail).isEmpty())
    }

    @Test
    fun sentMessageEndingInAReferenceDrawsAChip() {
        val tokens = ComposerChipTokenizer.tokens(
            inDraft = "please run /ask-matt",
            catalog = catalog,
            isComplete = true,
        )

        assertEquals(listOf("/ask-matt"), tokens.map { it.source })
        assertEquals(11, tokens.first().rangeStart)
        assertEquals(20, tokens.first().rangeEnd)
    }

    @Test
    fun spokenTextKeepsTextOnBothSidesOfEveryChip() {
        val draft = "/ask-matt then /babysit-pr now"
        val tokens = ComposerChipTokenizer.tokens(draft, catalog)

        assertEquals(2, tokens.size)
        assertEquals(
            "ask-matt then babysit-pr now",
            ComposerChipTokenizer.spokenText(draft, tokens),
        )
    }

    @Test
    fun sourceTextSerializesChipsBackToTheExactPromptText() {
        val draft = "read @src/Chat/ChatView.swift then /ask-matt now"
        val tokens = ComposerChipTokenizer.tokens(draft, fileCatalog)

        assertEquals(2, tokens.size)
        assertEquals(draft, ComposerChipTokenizer.sourceText(draft, tokens))
        assertEquals(draft, tokens.fold(draft) { text, token -> text.replaceFirst(token.source, token.source) })
    }
}
