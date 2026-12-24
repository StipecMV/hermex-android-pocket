package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #612: the composer model pill collapsed to 0dp on a narrow phone because it was the row's
 * only weighted child beside the fixed Reasoning pill (min 84dp), the Fast pill and three 48dp
 * buttons. The layout policy keeps the mode pills beside the model only while a readable model
 * width remains, and wraps them onto the line below otherwise.
 */
class ComposerPillLayoutTest {

    @Test
    fun theModelPillKeepsAReadableWidthAtEveryPhoneWidth() {
        for (width in listOf(240, 260, 280, 300, 320, 340, 360, 384, 412, 440, 480)) {
            for (showsReasoning in listOf(false, true)) {
                for (showsFast in listOf(false, true)) {
                    val modelWidth = ComposerPillLayout.modelPillWidthDp(
                        screenWidthDp = width,
                        showsReasoning = showsReasoning,
                        showsFast = showsFast,
                    )
                    assertTrue(
                        "width $width (reasoning=$showsReasoning, fast=$showsFast) gave the model pill $modelWidth dp",
                        modelWidth >= ComposerPillLayout.MODEL_PILL_MIN_WIDTH_DP,
                    )
                }
            }
        }
    }

    @Test
    fun modePillsShareTheModelRowOnlyWhenTheModelStaysReadable() {
        assertTrue("a 360dp phone has room beside both pills", ComposerPillLayout.modePillsShareModelRow(360, true, true))
        assertTrue("a 320dp phone still leaves 144dp for the model", ComposerPillLayout.modePillsShareModelRow(320, true, true))
        assertFalse(
            "a 240dp phone wraps the mode pills instead of squashing the model to 0",
            ComposerPillLayout.modePillsShareModelRow(240, true, true),
        )
        // With no mode pills the model keeps the row's whole content width.
        assertEquals(300, ComposerPillLayout.modelPillWidthDp(320, showsReasoning = false, showsFast = false))
        assertEquals(340, ComposerPillLayout.modelPillWidthDp(360, showsReasoning = false, showsFast = false))
    }

    @Test
    fun aNarrowPhoneStacksTheModePillsBelowTheModel() {
        assertEquals(220, ComposerPillLayout.modelPillWidthDp(240, showsReasoning = true, showsFast = true))
        assertEquals(104, ComposerPillLayout.modelPillWidthDp(280, showsReasoning = true, showsFast = true))
        assertEquals(144, ComposerPillLayout.modelPillWidthDp(320, showsReasoning = true, showsFast = true))
    }
}
