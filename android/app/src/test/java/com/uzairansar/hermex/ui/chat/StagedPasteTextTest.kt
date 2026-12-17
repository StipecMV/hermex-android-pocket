package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ported from iOS `StagedPasteText` cases in `HermesChatAttachmentTests.swift` (#1889). */
class StagedPasteTextTest {
    @Test
    fun readsShortUtf8AsWholeText() {
        val text = StagedPasteText.from("héllo\r\n".toByteArray())

        assertNotNull(text)
        assertEquals("héllo\r\n", text!!.text)
        assertEquals(8, text.totalBytes)
        assertTrue(text.isWhole)
    }

    @Test
    fun truncatesLongTextAtTheEditableLimitOnACharacterBoundary() {
        val padding = "a".repeat(StagedPasteText.EDITABLE_BYTES - 1)
        val bytes = (padding + "é" + "tail").toByteArray()

        val text = StagedPasteText.from(bytes)

        assertNotNull(text)
        assertEquals(StagedPasteText.EDITABLE_BYTES - 1, text!!.text.length)
        assertEquals(bytes.size, text.totalBytes)
        assertFalse(text.isWhole)
    }

    @Test
    fun refusesBytesThatAreNotUtf8Text() {
        assertNull(StagedPasteText.from(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00)))
    }
}
