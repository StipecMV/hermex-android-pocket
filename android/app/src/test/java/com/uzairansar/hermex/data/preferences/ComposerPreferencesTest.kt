package com.uzairansar.hermex.data.preferences

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerPreferencesTest {
    @Test
    fun composerPreferencesDefaultOffLikeIos() {
        val preferences = ComposerPreferences()

        assertFalse(preferences.dismissKeyboardAfterSend)
        assertFalse(preferences.returnSends)
    }

    @Test
    fun composerPreferencesKeepTheTwoTogglesIndependent() {
        val dismissOnly = ComposerPreferences(dismissKeyboardAfterSend = true)
        assertTrue(dismissOnly.dismissKeyboardAfterSend)
        assertFalse(dismissOnly.returnSends)

        val returnOnly = ComposerPreferences(returnSends = true)
        assertFalse(returnOnly.dismissKeyboardAfterSend)
        assertTrue(returnOnly.returnSends)
    }
}
