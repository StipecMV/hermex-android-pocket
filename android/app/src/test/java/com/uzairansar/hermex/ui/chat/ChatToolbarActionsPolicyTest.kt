package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatToolbarActionsPolicyTest {
    @Test
    fun anEmptyTrailingClusterIsNeverDrawn() {
        assertFalse(
            ChatToolbarActionsPolicy.showsTrailingCluster(
                showsFilesButton = false,
                showsGitControls = false,
                hasRepository = false,
                showsSessionActions = false,
                showsDelegatedWork = false,
            ),
        )
    }

    @Test
    fun anyVisibleTrailingActionKeepsTheCluster() {
        assertTrue(ChatToolbarActionsPolicy.showsTrailingCluster(false, false, false, true, false))
        assertTrue(ChatToolbarActionsPolicy.showsTrailingCluster(true, false, false, false, false))
        assertTrue(ChatToolbarActionsPolicy.showsTrailingCluster(false, true, true, false, false))
        assertFalse(ChatToolbarActionsPolicy.showsTrailingCluster(false, true, false, false, false))
        assertTrue(ChatToolbarActionsPolicy.showsTrailingCluster(false, false, false, false, true))
    }
}
