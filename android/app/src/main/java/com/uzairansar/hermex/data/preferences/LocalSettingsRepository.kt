package com.uzairansar.hermex.data.preferences

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.ui.bots.BotModeGate
import com.uzairansar.hermex.ui.bots.BotRosterRoomLayoutFlags
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale

private val Context.localSettingsDataStore by preferencesDataStore(
    name = "hermex_local_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

fun defaultRtlChatLayoutEnabled(locale: Locale = Locale.getDefault()): Boolean =
    locale.language.lowercase(Locale.US) in setOf("ar", "fa", "he", "iw", "ps", "sd", "ug", "ur", "yi")

enum class DictationProviderPreference(val storageValue: String, val settingsDescription: String) {
    ServerFirst("serverFirst", "Server first"),
    OnDeviceFirst("onDeviceFirst", "On-device first"),
    OnDeviceOnly("onDeviceOnly", "On-device only"),
    ;

    companion object {
        fun fromStorageValue(value: String?): DictationProviderPreference =
            entries.firstOrNull { it.storageValue == value } ?: ServerFirst
    }
}

data class ChatDisplaySettings(
    /** iOS `ThinkingAndToolCards` (#1254): Hidden / Collapsed / Expanded, stored under the iOS key. */
    val thinkingAndToolCards: ThinkingAndToolCards = ThinkingAndToolCards.Collapsed,
    /** iOS `foldsSettledTurnsKey`: settled turns collapse behind one row; on by default. */
    val foldsSettledTurns: Boolean = true,
    val hidesAttachmentPaths: Boolean = true,
    val showsAssistantTurnTimestamps: Boolean = false,
    val rtlChatLayoutEnabled: Boolean = defaultRtlChatLayoutEnabled(),
    val wrapsCodeBlockLines: Boolean = false,
    val streamedTextAnimationEnabled: Boolean = true,
    val showsStatusNotificationResponseExcerpts: Boolean = false,
    val showsResponseSpeed: Boolean = false,
    val showsChatFilesButton: Boolean = true,
    val showsChatGitControls: Boolean = true,
    /** iOS `chat.explainApprovalsInPlainWords`: off until the user opts in. */
    val explainsApprovals: Boolean = false,
) {
    /** Whether a chat shows thinking and tool cards at all (iOS `thinkingAndToolCards.showsCards`). */
    val showThinkingAndToolCards: Boolean
        get() = thinkingAndToolCards.showsCards

    /** Whether a thinking card starts expanded (iOS `thinkingAndToolCards.startsExpanded`). */
    val thinkingCardsStartExpanded: Boolean
        get() = thinkingAndToolCards.startsExpanded

    /** Whether a tool group starts expanded (iOS `thinkingAndToolCards.startsExpanded`). */
    val toolCardsStartExpanded: Boolean
        get() = thinkingAndToolCards.startsExpanded
}

data class SessionRowDisplaySettings(
    val showMessageCount: Boolean = true,
    val showWorkspace: Boolean = true,
    val showCronSessions: Boolean = true,
    val showSubagentSessions: Boolean = false,
)

data class MainPageDisplaySettings(
    val showTasks: Boolean = true,
    val showKanban: Boolean = true,
    val showSkills: Boolean = true,
    val showMemory: Boolean = true,
    val showInsights: Boolean = true,
    val showActiveProfile: Boolean = true,
    val showProjects: Boolean = true,
)

data class SessionIdentitySettings(
    val displayName: String = "Mobile User",
    val initials: String = "MU",
)

/** Persisted flag keys shared with iOS (`UserDefaults`) so a port keeps the same storage names. */
object LocalSettingsKeys {
    const val APP_LOCK_ENABLED = "appLockEnabled"
    const val STREAMING_PULSE_ENABLED = "appHaptics.streamingPulse.isEnabled"
    const val HAPTICS_ENABLED = "appHaptics.isEnabled"
}

/**
 * The local settings the Sessions screen reads and writes: the row and section display flags,
 * the per-server seen marks and room flags, and the Hermes host's client-side Profile scope
 * (iOS `HermesProfilePreference`). Extracted so the list's ViewModel can be exercised with an
 * in-memory store in JVM tests; [LocalSettingsRepository] is the app's only implementation.
 */
interface SessionListSettingsStore {
    fun showCliSessions(serverId: String): Flow<Boolean>
    fun showClaudeCodeSessions(serverId: String): Flow<Boolean>
    val sessionRowDisplaySettings: Flow<SessionRowDisplaySettings>
    val mainPageDisplaySettings: Flow<MainPageDisplaySettings>
    val tintPrimaryActionsWithThemeColor: Flow<Boolean>
    val botModeEnabled: Flow<Boolean>
    fun botSeen(serverId: String): Flow<Map<String, Double>>
    fun botRoomFlags(serverId: String): Flow<BotRosterRoomLayoutFlags>
    fun botSectionOrder(serverId: String): Flow<List<String>>
    fun sessionSeen(serverId: String): Flow<Map<String, Double>>
    suspend fun saveBotSeen(serverId: String, watermarks: Map<String, Double>)
    suspend fun saveBotRoomFlags(serverId: String, flags: BotRosterRoomLayoutFlags)
    suspend fun saveBotSectionOrder(serverId: String, ids: List<String>)
    suspend fun saveSessionSeen(serverId: String, watermarks: Map<String, Double>)

    /** The Hermes Profile the user picked for [serverId]; null means the host's active one. */
    fun hermesSelectedProfile(serverId: String): Flow<String?>
    suspend fun saveHermesSelectedProfile(serverId: String, profile: String?)
    fun hermesShowsAllProfiles(serverId: String): Flow<Boolean>
    suspend fun saveHermesShowsAllProfiles(serverId: String, showsAll: Boolean)
}

class LocalSettingsRepository(context: Context) : SessionListSettingsStore, KanbanBoardSelectionStore, AppAppearanceStore {
    private val dataStore = context.applicationContext.localSettingsDataStore

    val themeMode: Flow<AppThemeMode> = dataStore.data.map { preferences ->
        AppThemeMode.fromStorageValue(preferences[THEME_MODE])
    }

    /** The app-wide accent pick `set_theme` writes (#1727); null is the theme's own accent. */
    override val accentHex: Flow<String?> = dataStore.data.map { preferences ->
        preferences[ACCENT_HEX]
    }

    val streamingSendBehavior: Flow<StreamingSendBehavior> = dataStore.data.map { preferences ->
        StreamingSendBehavior.fromStorageValue(preferences[STREAMING_SEND_BEHAVIOR])
    }

    val dictationProviderPreference: Flow<DictationProviderPreference> = dataStore.data.map { preferences ->
        DictationProviderPreference.fromStorageValue(preferences[DICTATION_PROVIDER_PREFERENCE])
    }

    /**
     * Settings' composer toggles (`SettingsAppPages.swift:8-9`), read by the chat composer.
     * Both default off, and persist under the same keys iOS uses.
     */
    val composerPreferences: Flow<ComposerPreferences> = dataStore.data.map { preferences ->
        ComposerPreferences(
            dismissKeyboardAfterSend = preferences[DISMISS_KEYBOARD_AFTER_SEND] ?: false,
            returnSends = preferences[RETURN_SENDS] ?: false,
            showsPromptCacheTimer = preferences[SHOWS_PROMPT_CACHE_TIMER] ?: false,
            completionPosition = CompletionPosition.fromStorageValue(preferences[COMPLETION_POSITION]),
        )
    }

    override val tintPrimaryActionsWithThemeColor: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[TINTS_PRIMARY_ACTIONS_WITH_THEME_COLOR] ?: false
    }

    val hapticsEnabled: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[HAPTICS_ENABLED] ?: true
    }

    /** Opt-in tick while assistant text streams (iOS `AppHaptics.streamingPulseIsEnabledKey`). */
    val streamingPulseEnabled: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[STREAMING_PULSE_ENABLED] ?: false
    }

    /** App-wide app lock switch, stored under iOS `AppLock.enabledKey` (`appLockEnabled`). */
    val appLockEnabled: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[APP_LOCK_ENABLED] ?: false
    }

    /**
     * Bot Mode switch (iOS `BotModeGate`, commit `2edc8166`): app-wide, persisted under the
     * same key iOS uses. Bot Mode shipped in #566 S8 (#614), so unset storage reads on and
     * only a stored `false` (the Settings toggle off) disables it.
     */
    override val botModeEnabled: Flow<Boolean> = dataStore.data.map { preferences ->
        BotModeGate.isEnabled(preferences[BOT_MODE_ENABLED])
    }

    val sessionIdentitySettings: Flow<SessionIdentitySettings> = dataStore.data.map { preferences ->
        SessionIdentitySettings(
            displayName = preferences[SESSION_IDENTITY_DISPLAY_NAME] ?: "Mobile User",
            initials = preferences[SESSION_IDENTITY_INITIALS] ?: "MU",
        )
    }

    val headerLogoColorHex: Flow<String> = dataStore.data.map { preferences ->
        preferences[HEADER_LOGO_COLOR_HEX] ?: "#FFD700"
    }

    val chatDisplaySettings: Flow<ChatDisplaySettings> = dataStore.data.map { preferences ->
        val thinkingMigration = migrateThinkingAndToolCards(
            storedValue = preferences[THINKING_AND_TOOL_CARDS],
            legacyShowsCards = preferences[LEGACY_SHOW_THINKING_AND_TOOL_CARDS],
            legacyThinkingExpanded = preferences[LEGACY_THINKING_CARDS_START_EXPANDED],
            legacyToolsExpanded = preferences[LEGACY_TOOL_CARDS_START_EXPANDED],
        )
        ChatDisplaySettings(
            thinkingAndToolCards = thinkingMigration.mode
                ?: ThinkingAndToolCards.fromStorageValue(preferences[THINKING_AND_TOOL_CARDS]),
            foldsSettledTurns = preferences[FOLDS_SETTLED_TURNS] ?: true,
            hidesAttachmentPaths = preferences[HIDES_ATTACHMENT_PATHS] ?: true,
            showsAssistantTurnTimestamps = preferences[SHOWS_ASSISTANT_TURN_TIMESTAMPS] ?: false,
            rtlChatLayoutEnabled = preferences[RTL_CHAT_LAYOUT_ENABLED] ?: defaultRtlChatLayoutEnabled(),
            wrapsCodeBlockLines = preferences[WRAPS_CODE_BLOCK_LINES] ?: false,
            streamedTextAnimationEnabled = preferences[STREAMED_TEXT_ANIMATION_ENABLED] ?: true,
            showsStatusNotificationResponseExcerpts = preferences[SHOWS_STATUS_NOTIFICATION_RESPONSE_EXCERPTS] ?: false,
            showsResponseSpeed = preferences[SHOWS_RESPONSE_SPEED] ?: false,
            showsChatFilesButton = preferences[SHOWS_CHAT_FILES_BUTTON] ?: true,
            showsChatGitControls = preferences[SHOWS_CHAT_GIT_CONTROLS] ?: true,
            explainsApprovals = preferences[EXPLAINS_APPROVALS] ?: false,
        )
    }

    override val sessionRowDisplaySettings: Flow<SessionRowDisplaySettings> = dataStore.data.map { preferences ->
        SessionRowDisplaySettings(
            showMessageCount = preferences[SESSION_ROW_SHOW_MESSAGE_COUNT] ?: true,
            showWorkspace = preferences[SESSION_ROW_SHOW_WORKSPACE] ?: true,
            showCronSessions = preferences[SESSION_ROW_SHOW_CRON_SESSIONS] ?: true,
            showSubagentSessions = preferences[SESSION_ROW_SHOW_SUBAGENT_SESSIONS] ?: false,
        )
    }

    override val mainPageDisplaySettings: Flow<MainPageDisplaySettings> = dataStore.data.map { preferences ->
        MainPageDisplaySettings(
            showTasks = preferences[MAIN_PAGE_SHOW_TASKS] ?: true,
            showKanban = preferences[MAIN_PAGE_SHOW_KANBAN] ?: true,
            showSkills = preferences[MAIN_PAGE_SHOW_SKILLS] ?: true,
            showMemory = preferences[MAIN_PAGE_SHOW_MEMORY] ?: true,
            showInsights = preferences[MAIN_PAGE_SHOW_INSIGHTS] ?: true,
            showActiveProfile = preferences[MAIN_PAGE_SHOW_ACTIVE_PROFILE] ?: true,
            showProjects = preferences[MAIN_PAGE_SHOW_PROJECTS] ?: true,
        )
    }

    val responseCompletionNotificationsEnabled: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[RESPONSE_COMPLETION_NOTIFICATIONS_ENABLED] ?: false
    }

    val hasRequestedResponseCompletionNotificationPermission: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[RESPONSE_COMPLETION_NOTIFICATION_PERMISSION_REQUESTED] ?: false
    }

    /**
     * The one-time notification offer after a run starts from the phone (iOS
     * `NotificationOffer.hasOfferedKey`, #863): per install, and set before the offer is
     * shown so a relaunch or another chat never asks again.
     */
    val notificationOfferHasOffered: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[NOTIFICATION_OFFER_HAS_OFFERED] ?: false
    }

    val favoriteModelKeys: Flow<List<ModelFavoriteKey>> = dataStore.data.map { preferences ->
        decodeModelKeys(preferences[FAVORITE_MODEL_KEYS]).deduplicatedModelKeys()
    }

    val recentModelKeys: Flow<List<ModelFavoriteKey>> = dataStore.data.map { preferences ->
        decodeModelKeys(preferences[RECENT_MODEL_KEYS]).limitedDeduplicatedModelKeys()
    }

    override suspend fun setThemeMode(mode: AppThemeMode) {
        dataStore.edit { preferences ->
            preferences[THEME_MODE] = mode.storageValue
        }
    }

    /** Where Settings > Appearance keeps the accent (iOS `appearance.accentHex`, #1727). */
    override suspend fun setAccentHex(hex: String?) {
        dataStore.edit { preferences ->
            if (hex == null) preferences.remove(ACCENT_HEX) else preferences[ACCENT_HEX] = hex
        }
    }

    suspend fun setStreamingSendBehavior(behavior: StreamingSendBehavior) {
        dataStore.edit { preferences ->
            preferences[STREAMING_SEND_BEHAVIOR] = behavior.storageValue
        }
    }

    suspend fun setTintPrimaryActionsWithThemeColor(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[TINTS_PRIMARY_ACTIONS_WITH_THEME_COLOR] = enabled
        }
    }

    suspend fun setHapticsEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[HAPTICS_ENABLED] = enabled
        }
    }

    suspend fun setStreamingPulseEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[STREAMING_PULSE_ENABLED] = enabled
        }
    }

    suspend fun setAppLockEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[APP_LOCK_ENABLED] = enabled
        }
    }

    suspend fun setBotModeEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[BOT_MODE_ENABLED] = enabled
        }
    }

    suspend fun setSessionIdentityDisplayName(displayName: String) {
        dataStore.edit { preferences ->
            preferences[SESSION_IDENTITY_DISPLAY_NAME] = displayName.take(80)
        }
    }

    suspend fun setSessionIdentityInitials(initials: String) {
        val normalized = initials
            .filter { it.isLetterOrDigit() }
            .take(3)
            .uppercase(Locale.US)
        dataStore.edit { preferences ->
            preferences[SESSION_IDENTITY_INITIALS] = normalized
        }
    }

    suspend fun setHeaderLogoColorHex(colorHex: String) {
        dataStore.edit { preferences ->
            preferences[HEADER_LOGO_COLOR_HEX] = colorHex
        }
    }

    suspend fun setSessionIdentity(
        displayName: String,
        initials: String,
        headerLogoColorHex: String,
    ) {
        val normalizedInitials = initials
            .filter { it.isLetterOrDigit() }
            .take(3)
            .uppercase(Locale.US)
        dataStore.edit { preferences ->
            preferences[SESSION_IDENTITY_DISPLAY_NAME] = displayName.take(80)
            preferences[SESSION_IDENTITY_INITIALS] = normalizedInitials
            preferences[HEADER_LOGO_COLOR_HEX] = headerLogoColorHex
        }
    }

    override fun showCliSessions(serverId: String): Flow<Boolean> =
        dataStore.data.map { preferences ->
            preferences[showCliSessionsKey(serverId)] ?: true
        }

    suspend fun currentShowCliSessions(serverId: String): Boolean =
        showCliSessions(serverId).first()

    suspend fun setShowCliSessions(serverId: String, enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[showCliSessionsKey(serverId)] = enabled
        }
    }

    suspend fun setDictationProviderPreference(preference: DictationProviderPreference) {
        dataStore.edit { preferences ->
            preferences[DICTATION_PROVIDER_PREFERENCE] = preference.storageValue
        }
    }

    suspend fun setDismissKeyboardAfterSend(enabled: Boolean) = setBoolean(DISMISS_KEYBOARD_AFTER_SEND, enabled)

    suspend fun setReturnSends(enabled: Boolean) = setBoolean(RETURN_SENDS, enabled)

    /** Settings' Prompt Cache Timer (`showsPromptCacheTimerKey`, iOS #1919). */
    suspend fun setShowsPromptCacheTimer(enabled: Boolean) = setBoolean(SHOWS_PROMPT_CACHE_TIMER, enabled)

    suspend fun setCompletionPosition(position: CompletionPosition) {
        dataStore.edit { preferences ->
            preferences[COMPLETION_POSITION] = position.storageValue
        }
    }

    override fun showClaudeCodeSessions(serverId: String): Flow<Boolean> =
        dataStore.data.map { preferences ->
            preferences[showClaudeCodeSessionsKey(serverId)] ?: true
        }

    suspend fun currentShowClaudeCodeSessions(serverId: String): Boolean =
        showClaudeCodeSessions(serverId).first()

    suspend fun setShowClaudeCodeSessions(serverId: String, enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[showClaudeCodeSessionsKey(serverId)] = enabled
        }
    }

    suspend fun setThinkingAndToolCards(mode: ThinkingAndToolCards) {
        dataStore.edit { preferences ->
            preferences[THINKING_AND_TOOL_CARDS] = mode.storageValue
        }
    }

    suspend fun setFoldsSettledTurns(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[FOLDS_SETTLED_TURNS] = enabled
        }
    }

    /**
     * Runs the one-time Thinking & Tools migration (`ChatTranscriptDisplaySettings
     * .migrateThinkingAndToolCards`, called at launch): carries the legacy three toggles
     * into the new picker key and removes them. A no-op once no legacy keys exist.
     */
    suspend fun migrateLegacyThinkingAndToolCards() {
        dataStore.edit { preferences ->
            val migration = migrateThinkingAndToolCards(
                storedValue = preferences[THINKING_AND_TOOL_CARDS],
                legacyShowsCards = preferences[LEGACY_SHOW_THINKING_AND_TOOL_CARDS],
                legacyThinkingExpanded = preferences[LEGACY_THINKING_CARDS_START_EXPANDED],
                legacyToolsExpanded = preferences[LEGACY_TOOL_CARDS_START_EXPANDED],
            )
            migration.mode?.let { preferences[THINKING_AND_TOOL_CARDS] = it.storageValue }
            if (migration.clearsLegacyKeys) {
                preferences.remove(LEGACY_SHOW_THINKING_AND_TOOL_CARDS)
                preferences.remove(LEGACY_THINKING_CARDS_START_EXPANDED)
                preferences.remove(LEGACY_TOOL_CARDS_START_EXPANDED)
            }
        }
    }

    suspend fun setHidesAttachmentPaths(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[HIDES_ATTACHMENT_PATHS] = enabled
        }
    }

    suspend fun setShowsAssistantTurnTimestamps(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[SHOWS_ASSISTANT_TURN_TIMESTAMPS] = enabled
        }
    }

    suspend fun setRtlChatLayoutEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[RTL_CHAT_LAYOUT_ENABLED] = enabled
        }
    }

    suspend fun setWrapsCodeBlockLines(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[WRAPS_CODE_BLOCK_LINES] = enabled
        }
    }

    suspend fun setStreamedTextAnimationEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[STREAMED_TEXT_ANIMATION_ENABLED] = enabled
        }
    }

    suspend fun setShowsStatusNotificationResponseExcerpts(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[SHOWS_STATUS_NOTIFICATION_RESPONSE_EXCERPTS] = enabled
        }
    }

    suspend fun setShowsResponseSpeed(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[SHOWS_RESPONSE_SPEED] = enabled
        }
    }

    suspend fun setShowsChatFilesButton(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[SHOWS_CHAT_FILES_BUTTON] = enabled
        }
    }

    suspend fun setShowsChatGitControls(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[SHOWS_CHAT_GIT_CONTROLS] = enabled
        }
    }

    suspend fun setExplainsApprovals(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[EXPLAINS_APPROVALS] = enabled
        }
    }

    suspend fun setSessionRowShowMessageCount(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[SESSION_ROW_SHOW_MESSAGE_COUNT] = enabled
        }
    }

    suspend fun setSessionRowShowWorkspace(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[SESSION_ROW_SHOW_WORKSPACE] = enabled
        }
    }

    suspend fun setShowCronSessions(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[SESSION_ROW_SHOW_CRON_SESSIONS] = enabled
        }
    }

    suspend fun setShowSubagentSessions(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[SESSION_ROW_SHOW_SUBAGENT_SESSIONS] = enabled
        }
    }

    suspend fun setShowTasksSection(enabled: Boolean) = setBoolean(MAIN_PAGE_SHOW_TASKS, enabled)

    suspend fun setShowKanbanSection(enabled: Boolean) = setBoolean(MAIN_PAGE_SHOW_KANBAN, enabled)

    suspend fun setShowSkillsSection(enabled: Boolean) = setBoolean(MAIN_PAGE_SHOW_SKILLS, enabled)

    suspend fun setShowMemorySection(enabled: Boolean) = setBoolean(MAIN_PAGE_SHOW_MEMORY, enabled)

    suspend fun setShowInsightsSection(enabled: Boolean) = setBoolean(MAIN_PAGE_SHOW_INSIGHTS, enabled)

    suspend fun setShowActiveProfileSection(enabled: Boolean) = setBoolean(MAIN_PAGE_SHOW_ACTIVE_PROFILE, enabled)

    suspend fun setShowProjectsSection(enabled: Boolean) = setBoolean(MAIN_PAGE_SHOW_PROJECTS, enabled)

    suspend fun setResponseCompletionNotificationsEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[RESPONSE_COMPLETION_NOTIFICATIONS_ENABLED] = enabled
        }
    }

    suspend fun setHasRequestedResponseCompletionNotificationPermission(requested: Boolean) {
        dataStore.edit { preferences ->
            preferences[RESPONSE_COMPLETION_NOTIFICATION_PERMISSION_REQUESTED] = requested
        }
    }

    suspend fun setNotificationOfferHasOffered(offered: Boolean) {
        dataStore.edit { preferences ->
            preferences[NOTIFICATION_OFFER_HAS_OFFERED] = offered
        }
    }

    suspend fun toggleFavoriteModel(model: ModelSummary) {
        val key = model.favoriteKeyOrNull() ?: return
        dataStore.edit { preferences ->
            val keys = decodeModelKeys(preferences[FAVORITE_MODEL_KEYS])
            val next = if (key in keys) {
                keys.filter { it != key }
            } else {
                keys + key
            }
            preferences[FAVORITE_MODEL_KEYS] = encodeModelKeys(next.deduplicatedModelKeys())
        }
    }

    suspend fun removeFavoriteModel(model: ModelSummary) {
        val key = model.favoriteKeyOrNull() ?: return
        dataStore.edit { preferences ->
            preferences[FAVORITE_MODEL_KEYS] = encodeModelKeys(
                decodeModelKeys(preferences[FAVORITE_MODEL_KEYS])
                    .filter { it != key }
                    .deduplicatedModelKeys(),
            )
        }
    }

    suspend fun recordRecentModel(model: ModelSummary) {
        val key = model.favoriteKeyOrNull() ?: return
        dataStore.edit { preferences ->
            preferences[RECENT_MODEL_KEYS] = encodeModelKeys(
                (listOf(key) + decodeModelKeys(preferences[RECENT_MODEL_KEYS]))
                    .limitedDeduplicatedModelKeys(),
            )
        }
    }

    suspend fun removeRecentModel(model: ModelSummary) {
        val key = model.favoriteKeyOrNull() ?: return
        dataStore.edit { preferences ->
            preferences[RECENT_MODEL_KEYS] = encodeModelKeys(
                decodeModelKeys(preferences[RECENT_MODEL_KEYS])
                    .filter { it != key }
                    .limitedDeduplicatedModelKeys(),
            )
        }
    }

    override suspend fun savedKanbanBoard(serverId: String): String? =
        dataStore.data
            .map { preferences -> preferences[kanbanBoardKey(serverId)]?.trim()?.takeIf(String::isNotEmpty) }
            .first()

    override suspend fun saveKanbanBoard(serverId: String, slug: String?) {
        val normalized = slug?.trim()?.takeIf(String::isNotEmpty)
        dataStore.edit { preferences ->
            if (normalized != null) {
                preferences[kanbanBoardKey(serverId)] = normalized
            } else {
                preferences.remove(kanbanBoardKey(serverId))
            }
        }
    }

    /**
     * Bot roster seen watermarks, Profile name to the canonical chat's last activity the user
     * has read (iOS `BotInbox.seen`, `BotInbox.swift:336-355`). Keyed by server like the other
     * per-host preferences, so two hosts' `default` bot never share a watermark.
     */
    override fun botSeen(serverId: String): Flow<Map<String, Double>> =
        dataStore.data.map { preferences -> decodeBotSeen(preferences[botSeenKey(serverId)]) }

    override suspend fun saveBotSeen(serverId: String, watermarks: Map<String, Double>) {
        dataStore.edit { preferences ->
            if (watermarks.isEmpty()) {
                preferences.remove(botSeenKey(serverId))
            } else {
                preferences[botSeenKey(serverId)] = MODEL_KEY_JSON.encodeToString(watermarks)
            }
        }
    }

    /**
     * Device-local order of Desktop's named sections (iOS `BotSectionOrderStore`,
     * `BotInbox.swift:1010-1030`): the ids this phone placed. Desktop's own order lives in
     * its plugin storage and is never read or written from here. Keyed by server like the
     * other per-host preferences; an empty order removes the key, back to A–Z.
     */
    override fun botSectionOrder(serverId: String): Flow<List<String>> =
        dataStore.data.map { preferences -> decodeBotSectionOrder(preferences[botSectionOrderKey(serverId)]) }

    override suspend fun saveBotSectionOrder(serverId: String, ids: List<String>) {
        dataStore.edit { preferences ->
            if (ids.isEmpty()) {
                preferences.remove(botSectionOrderKey(serverId))
            } else {
                preferences[botSectionOrderKey(serverId)] = MODEL_KEY_JSON.encodeToString(ids)
            }
        }
    }

    /**
     * Phone-local pin and hide marks for group rooms (iOS `BotRoomOrganizeStore`,
     * `BotInbox.swift:1034-1056`). The host keeps no such state for rooms, so a pin made here
     * never shows in Desktop or on another phone. Keyed by server like the other per-host
     * preferences; the iOS key names only the connection, and the Android equivalent of one
     * connection is this server's roster.
     */
    override fun botRoomFlags(serverId: String): Flow<BotRosterRoomLayoutFlags> =
        dataStore.data.map { preferences -> decodeBotRoomFlags(preferences[botRoomFlagsKey(serverId)]) }

    override suspend fun saveBotRoomFlags(serverId: String, flags: BotRosterRoomLayoutFlags) {
        dataStore.edit { preferences ->
            preferences[botRoomFlagsKey(serverId)] = encodeBotRoomFlags(flags)
        }
    }

    /**
     * Session row seen watermarks, session id to the newest server timestamp this device has
     * shown (iOS `SessionUnreadStore`, `SessionListViewModel.swift:271,790`). Keyed by server
     * like the other per-host preferences, so two hosts' rows never share a mark.
     */
    override fun sessionSeen(serverId: String): Flow<Map<String, Double>> =
        dataStore.data.map { preferences -> decodeBotSeen(preferences[sessionSeenKey(serverId)]) }

    override suspend fun saveSessionSeen(serverId: String, watermarks: Map<String, Double>) {
        dataStore.edit { preferences ->
            if (watermarks.isEmpty()) {
                preferences.remove(sessionSeenKey(serverId))
            } else {
                preferences[sessionSeenKey(serverId)] = MODEL_KEY_JSON.encodeToString(watermarks)
            }
        }
    }

    /**
     * The Hermes Profile the user picked for [serverId], under iOS
     * `HermesProfilePreference.key(for:)`'s name (`hermes.selectedProfile|<server>`). Absent
     * means the host's own active Profile, the behaviour before client-side scope existed.
     */
    override fun hermesSelectedProfile(serverId: String): Flow<String?> =
        dataStore.data.map { preferences ->
            preferences[hermesSelectedProfileKey(serverId)]?.trim()?.takeIf { it.isNotEmpty() }
        }

    override suspend fun saveHermesSelectedProfile(serverId: String, profile: String?) {
        val normalized = profile?.trim()?.takeIf { it.isNotEmpty() }
        dataStore.edit { preferences ->
            if (normalized != null) {
                preferences[hermesSelectedProfileKey(serverId)] = normalized
            } else {
                preferences.remove(hermesSelectedProfileKey(serverId))
            }
        }
    }

    /** Whether the Hermes list shows every Profile at once for [serverId] (iOS `sessionsShowAllProfiles`). */
    override fun hermesShowsAllProfiles(serverId: String): Flow<Boolean> =
        dataStore.data.map { preferences ->
            preferences[hermesShowsAllProfilesKey(serverId)] ?: false
        }

    override suspend fun saveHermesShowsAllProfiles(serverId: String, showsAll: Boolean) {
        dataStore.edit { preferences ->
            if (showsAll) {
                preferences[hermesShowsAllProfilesKey(serverId)] = true
            } else {
                preferences.remove(hermesShowsAllProfilesKey(serverId))
            }
        }
    }

    private suspend fun setBoolean(key: androidx.datastore.preferences.core.Preferences.Key<Boolean>, enabled: Boolean) {
        dataStore.edit { preferences -> preferences[key] = enabled }
    }

    private companion object {
        val MODEL_KEY_JSON = Json { ignoreUnknownKeys = true }
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val ACCENT_HEX = stringPreferencesKey("appearance.accentHex")
        val STREAMING_SEND_BEHAVIOR = stringPreferencesKey("streamingSendBehavior")
        val DICTATION_PROVIDER_PREFERENCE = stringPreferencesKey("composerSTTProviderPreference")
        // iOS `SessionChatPreferences.dismissKeyboardKey` / `returnSendsKey`.
        val DISMISS_KEYBOARD_AFTER_SEND = booleanPreferencesKey("sessionChat.dismissKeyboardAfterSend")
        val RETURN_SENDS = booleanPreferencesKey("sessionChat.returnSends")
        // iOS `SessionChatPreferences.showsPromptCacheTimerKey` (#1919).
        val SHOWS_PROMPT_CACHE_TIMER = booleanPreferencesKey("sessionChat.showsPromptCacheTimer")
        val TINTS_PRIMARY_ACTIONS_WITH_THEME_COLOR = booleanPreferencesKey("appearance.tintsPrimaryActionsWithThemeColor")
        val HAPTICS_ENABLED = booleanPreferencesKey(LocalSettingsKeys.HAPTICS_ENABLED)
        val STREAMING_PULSE_ENABLED = booleanPreferencesKey(LocalSettingsKeys.STREAMING_PULSE_ENABLED)
        val APP_LOCK_ENABLED = booleanPreferencesKey(LocalSettingsKeys.APP_LOCK_ENABLED)
        val BOT_MODE_ENABLED = booleanPreferencesKey(BotModeGate.StorageKey)
        val SESSION_IDENTITY_DISPLAY_NAME = stringPreferencesKey("sessionIdentity.displayName")
        val SESSION_IDENTITY_INITIALS = stringPreferencesKey("sessionIdentity.initials")
        val HEADER_LOGO_COLOR_HEX = stringPreferencesKey("appearance.headerLogoColorHex")
        // iOS `ChatTranscriptDisplaySettings` keys (#1254 / SettingsAppPages.swift:72-74).
        val THINKING_AND_TOOL_CARDS = stringPreferencesKey("chatTranscript.thinkingAndToolCards")
        val FOLDS_SETTLED_TURNS = booleanPreferencesKey("chatTranscript.foldsSettledTurns")
        val COMPLETION_POSITION = stringPreferencesKey("sessionChat.completionPosition")
        // Legacy Thinking & Tools toggles the picker replaced; read only by migration.
        val LEGACY_SHOW_THINKING_AND_TOOL_CARDS = booleanPreferencesKey("chatTranscript.showsThinkingAndToolCards")
        val LEGACY_THINKING_CARDS_START_EXPANDED = booleanPreferencesKey("chatTranscript.thinkingCardsStartExpanded")
        val LEGACY_TOOL_CARDS_START_EXPANDED = booleanPreferencesKey("chatTranscript.toolCardsStartExpanded")
        val HIDES_ATTACHMENT_PATHS = booleanPreferencesKey("chatTranscript.hidesAttachmentPaths")
        val SHOWS_ASSISTANT_TURN_TIMESTAMPS = booleanPreferencesKey("chatTranscript.showsAssistantTurnTimestamps")
        val RTL_CHAT_LAYOUT_ENABLED = booleanPreferencesKey("chatTranscript.rtlChatLayoutEnabled")
        val WRAPS_CODE_BLOCK_LINES = booleanPreferencesKey("chatTranscript.wrapsCodeBlockLines")
        val STREAMED_TEXT_ANIMATION_ENABLED = booleanPreferencesKey("chatTranscript.streamedTextAnimationEnabled")
        val SHOWS_STATUS_NOTIFICATION_RESPONSE_EXCERPTS = booleanPreferencesKey("chatTranscript.showsStatusNotificationResponseExcerpts")
        val SHOWS_RESPONSE_SPEED = booleanPreferencesKey("chatTranscript.showsResponseSpeed")
        val SHOWS_CHAT_FILES_BUTTON = booleanPreferencesKey("chatToolbar.showsFilesButton")
        val SHOWS_CHAT_GIT_CONTROLS = booleanPreferencesKey("chatToolbar.showsGitControls")
        val EXPLAINS_APPROVALS = booleanPreferencesKey("chat.explainApprovalsInPlainWords")
        val SESSION_ROW_SHOW_MESSAGE_COUNT = booleanPreferencesKey("sessionRow.showMessageCount")
        val SESSION_ROW_SHOW_WORKSPACE = booleanPreferencesKey("sessionRow.showWorkspace")
        val SESSION_ROW_SHOW_CRON_SESSIONS = booleanPreferencesKey("sessionRow.showCronSessions")
        val SESSION_ROW_SHOW_SUBAGENT_SESSIONS = booleanPreferencesKey("sessionRow.showSubagentSessions")
        val MAIN_PAGE_SHOW_TASKS = booleanPreferencesKey("mainPage.showTasks")
        val MAIN_PAGE_SHOW_KANBAN = booleanPreferencesKey("mainPage.showKanban")
        val MAIN_PAGE_SHOW_SKILLS = booleanPreferencesKey("mainPage.showSkills")
        val MAIN_PAGE_SHOW_MEMORY = booleanPreferencesKey("mainPage.showMemory")
        val MAIN_PAGE_SHOW_INSIGHTS = booleanPreferencesKey("mainPage.showInsights")
        val MAIN_PAGE_SHOW_ACTIVE_PROFILE = booleanPreferencesKey("mainPage.showActiveProfile")
        val MAIN_PAGE_SHOW_PROJECTS = booleanPreferencesKey("mainPage.showProjects")
        val RESPONSE_COMPLETION_NOTIFICATIONS_ENABLED = booleanPreferencesKey("responseCompletionNotifications.isEnabled")
        val RESPONSE_COMPLETION_NOTIFICATION_PERMISSION_REQUESTED = booleanPreferencesKey("responseCompletionNotifications.hasRequestedPermission")
        val NOTIFICATION_OFFER_HAS_OFFERED = booleanPreferencesKey("notificationOffer.hasOffered")
        val FAVORITE_MODEL_KEYS = stringPreferencesKey("chatComposer.favoriteModels")
        val RECENT_MODEL_KEYS = stringPreferencesKey("chatComposer.recentModels")

        fun showCliSessionsKey(serverId: String) = booleanPreferencesKey("show_cli_sessions::$serverId")

        fun showClaudeCodeSessionsKey(serverId: String) = booleanPreferencesKey("show_claude_code_sessions::$serverId")

        fun kanbanBoardKey(serverId: String) = stringPreferencesKey("kanban.selectedBoard::$serverId")

        fun botSeenKey(serverId: String) = stringPreferencesKey("bots.seen::$serverId")

        fun botSectionOrderKey(serverId: String) = stringPreferencesKey("bots.sectionOrder::$serverId")

        fun decodeBotSectionOrder(value: String?): List<String> =
            value
                ?.takeIf { it.isNotBlank() }
                ?.let { raw -> runCatching { MODEL_KEY_JSON.decodeFromString<List<String>>(raw) }.getOrNull() }
                .orEmpty()

        fun botRoomFlagsKey(serverId: String) = stringPreferencesKey("bots.rooms.flags::$serverId")

        fun sessionSeenKey(serverId: String) = stringPreferencesKey("sessions.seen::$serverId")

        // iOS `HermesProfilePreference.key(for:)` / `showsAllKey(for:)`.
        fun hermesSelectedProfileKey(serverId: String) = stringPreferencesKey("hermes.selectedProfile|$serverId")

        fun hermesShowsAllProfilesKey(serverId: String) = booleanPreferencesKey("hermes.sessionsShowAllProfiles|$serverId")

        fun decodeBotSeen(value: String?): Map<String, Double> =
            value
                ?.takeIf { it.isNotBlank() }
                ?.let { raw -> runCatching { MODEL_KEY_JSON.decodeFromString<Map<String, Double>>(raw) }.getOrNull() }
                ?.filterValues { it.isFinite() }
                .orEmpty()

        /** The room marks store's wire shape (iOS `BotRoomOrganizeStore`, stored sorted). */
        fun decodeBotRoomFlags(value: String?): BotRosterRoomLayoutFlags {
            val stored = value
                ?.takeIf { it.isNotBlank() }
                ?.let { raw ->
                    runCatching {
                        @Suppress("UNCHECKED_CAST")
                        MODEL_KEY_JSON.decodeFromString<Map<String, List<String>>>(raw)
                    }.getOrNull()
                }
                .orEmpty()
            return BotRosterRoomLayoutFlags(
                pinned = stored["pinned"]?.toSet().orEmpty(),
                hidden = stored["hidden"]?.toSet().orEmpty(),
            )
        }

        fun encodeBotRoomFlags(flags: BotRosterRoomLayoutFlags): String =
            MODEL_KEY_JSON.encodeToString(
                mapOf(
                    "pinned" to flags.pinned.sorted(),
                    "hidden" to flags.hidden.sorted(),
                ),
            )

        fun decodeModelKeys(value: String?): List<ModelFavoriteKey> =
            value
                ?.takeIf { it.isNotBlank() }
                ?.let { raw -> runCatching { MODEL_KEY_JSON.decodeFromString<List<ModelFavoriteKey>>(raw) }.getOrNull() }
                .orEmpty()

        fun encodeModelKeys(keys: List<ModelFavoriteKey>): String =
            MODEL_KEY_JSON.encodeToString(keys)
    }
}
