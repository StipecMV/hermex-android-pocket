package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.ui.localization.AndroidLocalizationCatalog
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/**
 * #566 S8 / #614: Bot Mode is finished, so the old "Bot Mode is a preview…" notice is gone from
 * the Bots screen and from the catalogue Android resolves copy through.
 */
class BotsPreviewNoticeTest {
    private val notice = "Bot Mode is a preview. Bots are the host's Profiles; tap one to open its chat."

    @Test
    fun thePreviewNoticeIsGoneFromTheCatalogue() {
        assertNull(AndroidLocalizationCatalog.resourceId(notice))
    }

    @Test
    fun theBotsScreenNoLongerDrawsThePreviewNotice() {
        val screen = listOf(
            File("src/main/java/com/uzairansar/hermex/ui/bots/BotsPreviewScreen.kt"),
            File("app/src/main/java/com/uzairansar/hermex/ui/bots/BotsPreviewScreen.kt"),
            File("android/app/src/main/java/com/uzairansar/hermex/ui/bots/BotsPreviewScreen.kt"),
        ).firstOrNull { it.isFile }
            ?: throw AssertionError("Cannot find BotsPreviewScreen.kt from ${File("").absolutePath}")
        val text = screen.readText()
        assertFalse("the preview notice row is still drawn", text.contains("bots_preview_note"))
        assertFalse("the preview notice copy is still referenced", text.contains("Bot Mode is a preview"))
    }
}
