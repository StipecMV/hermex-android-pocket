package com.uzairansar.hermex.ui.sessions

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Issue #693: the cross-chat "needs you" banner is an overlay in the full-screen chat Box, so it
 * has to carry `statusBarsPadding()` — without it the capsule drew at y=0 under the status bar
 * (clock and icons over its text) and was barely readable on device. It also carries the iOS
 * label's bell icon.
 */
class NeedsYouBannerInsetTest {

    private fun bannerSource(): String {
        val candidates = listOf(File("src/main/java"), File("app/src/main/java"), File("android/app/src/main/java"))
        val root = candidates.firstOrNull { it.isDirectory }
            ?: throw AssertionError("Cannot find the Android source root from ${File(".").absolutePath}")
        val file = File(root, "com/uzairansar/hermex/ui/sessions/CrossChatNeedsYou.kt")
        assertTrue("missing ${file.path}", file.isFile)
        return file.readText()
    }

    @Test
    fun theBannerClearsTheStatusBar() {
        val source = bannerSource()
        val padding = source.indexOf(".statusBarsPadding()")
        val horizontal = source.indexOf(".padding(horizontal = 16.dp")
        assertTrue("the banner applies statusBarsPadding()", padding >= 0)
        assertTrue("statusBarsPadding() comes before its own padding", padding < horizontal)
        assertTrue("the banner carries the iOS bell icon", source.contains("ic_hermex_bell"))
    }
}
