package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class ComposerReturnKeyPolicyTest {
    private fun action(
        returnSends: Boolean = true,
        isReturnKey: Boolean = true,
        shiftPressed: Boolean = false,
        altPressed: Boolean = false,
        canSend: Boolean = true,
    ) = ComposerReturnKeyPolicy.action(
        returnSends = returnSends,
        isReturnKey = isReturnKey,
        shiftPressed = shiftPressed,
        altPressed = altPressed,
        canSend = canSend,
    )

    @Test
    fun preferencesOffLeavesReturnToTheTextField() {
        assertEquals(ComposerReturnKeyAction.PassThrough, action(returnSends = false))
        assertEquals(ComposerReturnKeyAction.PassThrough, action(returnSends = false, canSend = false))
    }

    @Test
    fun returnSendsSendsWhenTheDraftCanGo() {
        assertEquals(ComposerReturnKeyAction.Send, action())
    }

    @Test
    fun returnOnABlockedDraftDoesNothingInsteadOfTypingANewline() {
        assertEquals(ComposerReturnKeyAction.Swallow, action(canSend = false))
    }

    @Test
    fun shiftReturnAndAltReturnStillTypeANewline() {
        assertEquals(ComposerReturnKeyAction.PassThrough, action(shiftPressed = true))
        assertEquals(ComposerReturnKeyAction.PassThrough, action(altPressed = true))
        assertEquals(ComposerReturnKeyAction.PassThrough, action(shiftPressed = true, canSend = false))
    }

    @Test
    fun otherKeysAreLeftAlone() {
        assertEquals(ComposerReturnKeyAction.PassThrough, action(isReturnKey = false))
        assertEquals(ComposerReturnKeyAction.PassThrough, action(isReturnKey = false, canSend = false))
    }

    @Test
    fun theOnScreenKeyboardShowsSendOnlyWhenReturnSendsIsOn() {
        assertEquals(ComposerImeAction.Send, ComposerReturnKeyPolicy.imeAction(returnSends = true))
        assertEquals(ComposerImeAction.Default, ComposerReturnKeyPolicy.imeAction(returnSends = false))
    }
}
