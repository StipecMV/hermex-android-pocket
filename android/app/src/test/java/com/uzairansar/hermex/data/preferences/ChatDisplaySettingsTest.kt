package com.uzairansar.hermex.data.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ChatDisplaySettingsTest {
    @Test
    fun streamingSendBehaviorDefaultsToSteerForUnknownStorageValue() {
        assertTrue(StreamingSendBehavior.fromStorageValue(null) == StreamingSendBehavior.Steer)
        assertTrue(StreamingSendBehavior.fromStorageValue("queue") == StreamingSendBehavior.Queue)
        assertTrue(StreamingSendBehavior.fromStorageValue("interrupt") == StreamingSendBehavior.Interrupt)
        assertTrue(StreamingSendBehavior.fromStorageValue("future") == StreamingSendBehavior.Steer)
    }

    @Test
    fun dictationProviderDefaultsToServerFirstForUnknownStorageValue() {
        assertTrue(DictationProviderPreference.fromStorageValue(null) == DictationProviderPreference.ServerFirst)
        assertTrue(DictationProviderPreference.fromStorageValue("onDeviceFirst") == DictationProviderPreference.OnDeviceFirst)
        assertTrue(DictationProviderPreference.fromStorageValue("onDeviceOnly") == DictationProviderPreference.OnDeviceOnly)
        assertTrue(DictationProviderPreference.fromStorageValue("future") == DictationProviderPreference.ServerFirst)
    }

    @Test
    fun rtlChatLayoutDefaultFollowsPrimaryRtlLanguage() {
        assertTrue(defaultRtlChatLayoutEnabled(Locale.forLanguageTag("ar")))
        assertTrue(defaultRtlChatLayoutEnabled(Locale.forLanguageTag("he")))
        assertTrue(defaultRtlChatLayoutEnabled(Locale.forLanguageTag("ur")))
        assertFalse(defaultRtlChatLayoutEnabled(Locale.forLanguageTag("en")))
    }

    @Test
    fun sessionRowDisplaySettingsDefaultToIosVisibleRows() {
        val settings = SessionRowDisplaySettings()

        assertTrue(settings.showMessageCount)
        assertTrue(settings.showWorkspace)
        assertTrue(settings.showCronSessions)
        assertFalse(settings.showSubagentSessions)
    }

    @Test
    fun statusNotificationResponseExcerptsDefaultToPrivate() {
        assertFalse(ChatDisplaySettings().showsStatusNotificationResponseExcerpts)
    }

    @Test
    fun parityVisibilityDefaultsKeepNavigationAvailable() {
        val chat = ChatDisplaySettings()
        assertFalse(chat.showsResponseSpeed)
        assertTrue(chat.showsChatFilesButton)
        assertTrue(chat.showsChatGitControls)

        val mainPage = MainPageDisplaySettings()
        assertTrue(mainPage.showTasks)
        assertTrue(mainPage.showKanban)
        assertTrue(mainPage.showSkills)
        assertTrue(mainPage.showMemory)
        assertTrue(mainPage.showInsights)
        assertTrue(mainPage.showActiveProfile)
        assertTrue(mainPage.showProjects)
    }

    @Test
    fun thinkingAndToolCardsHasThreeStatesLikeIos() {
        assertEquals(ThinkingAndToolCards.Collapsed, ThinkingAndToolCards.fromStorageValue(null))
        assertEquals(ThinkingAndToolCards.Hidden, ThinkingAndToolCards.fromStorageValue("hidden"))
        assertEquals(ThinkingAndToolCards.Collapsed, ThinkingAndToolCards.fromStorageValue("collapsed"))
        assertEquals(ThinkingAndToolCards.Expanded, ThinkingAndToolCards.fromStorageValue("expanded"))
        assertEquals(ThinkingAndToolCards.Collapsed, ThinkingAndToolCards.fromStorageValue("future"))
        assertEquals("Hidden", ThinkingAndToolCards.Hidden.title)
        assertEquals("Collapsed", ThinkingAndToolCards.Collapsed.title)
        assertEquals("Expanded", ThinkingAndToolCards.Expanded.title)

        assertFalse(ThinkingAndToolCards.Hidden.showsCards)
        assertTrue(ThinkingAndToolCards.Collapsed.showsCards)
        assertTrue(ThinkingAndToolCards.Expanded.showsCards)
        assertFalse(ThinkingAndToolCards.Collapsed.startsExpanded)
        assertTrue(ThinkingAndToolCards.Expanded.startsExpanded)

        val chat = ChatDisplaySettings()
        assertEquals(ThinkingAndToolCards.Collapsed, chat.thinkingAndToolCards)
        assertTrue(chat.showThinkingAndToolCards)
        assertFalse(chat.thinkingCardsStartExpanded)
        assertFalse(chat.toolCardsStartExpanded)
        assertTrue(chat.foldsSettledTurns)
    }

    @Test
    fun legacyThinkingAndToolTogglesMigrateIntoThePicker() {
        assertEquals(
            ThinkingAndToolCards.Hidden,
            migrateThinkingAndToolCards(null, legacyShowsCards = false, legacyThinkingExpanded = null, legacyToolsExpanded = null).mode,
        )
        assertEquals(
            ThinkingAndToolCards.Expanded,
            migrateThinkingAndToolCards(null, legacyShowsCards = true, legacyThinkingExpanded = false, legacyToolsExpanded = true).mode,
        )
        assertEquals(
            ThinkingAndToolCards.Collapsed,
            migrateThinkingAndToolCards(null, legacyShowsCards = true, legacyThinkingExpanded = false, legacyToolsExpanded = false).mode,
        )

        val absent = migrateThinkingAndToolCards(null, null, null, null)
        assertNull(absent.mode)
        assertFalse(absent.clearsLegacyKeys)

        // A present new key wins and the legacy toggles are still cleared.
        val alreadyPicked = migrateThinkingAndToolCards("expanded", legacyShowsCards = false, null, null)
        assertNull(alreadyPicked.mode)
        assertTrue(alreadyPicked.clearsLegacyKeys)
    }
}
