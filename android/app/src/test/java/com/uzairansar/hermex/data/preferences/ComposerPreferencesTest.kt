package com.uzairansar.hermex.data.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerPreferencesTest {
    @Test
    fun composerPreferencesDefaultOffLikeIos() {
        val preferences = ComposerPreferences()

        assertFalse(preferences.dismissKeyboardAfterSend)
        assertFalse(preferences.returnSends)
        assertFalse(preferences.showsPromptCacheTimer)
    }

    @Test
    fun composerPreferencesKeepTheTogglesIndependent() {
        val dismissOnly = ComposerPreferences(dismissKeyboardAfterSend = true)
        assertTrue(dismissOnly.dismissKeyboardAfterSend)
        assertFalse(dismissOnly.returnSends)
        assertFalse(dismissOnly.showsPromptCacheTimer)

        val returnOnly = ComposerPreferences(returnSends = true)
        assertFalse(returnOnly.dismissKeyboardAfterSend)
        assertTrue(returnOnly.returnSends)
        assertFalse(returnOnly.showsPromptCacheTimer)

        val cacheTimerOnly = ComposerPreferences(showsPromptCacheTimer = true)
        assertFalse(cacheTimerOnly.dismissKeyboardAfterSend)
        assertFalse(cacheTimerOnly.returnSends)
        assertTrue(cacheTimerOnly.showsPromptCacheTimer)
    }

    @Test
    fun completionPositionDefaultsToLatestAndParsesIosValues() {
        val preferences = ComposerPreferences()
        assertEquals(CompletionPosition.Latest, preferences.completionPosition)
        assertEquals(CompletionPosition.Latest, CompletionPosition.fromStorageValue(null))
        assertEquals(CompletionPosition.Latest, CompletionPosition.fromStorageValue("latest"))
        assertEquals(CompletionPosition.Beginning, CompletionPosition.fromStorageValue("beginning"))
        assertEquals(CompletionPosition.Latest, CompletionPosition.fromStorageValue("future"))
        assertEquals("Keep at latest content", CompletionPosition.Latest.title)
        assertEquals("Show beginning of completed response", CompletionPosition.Beginning.title)
    }
}
