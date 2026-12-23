package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Action
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Button
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Copy
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Preference
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.PreferenceToggle
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Preferences
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Snapshot
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Tone
import com.uzairansar.hermex.ui.push.HermesPushNotificationsSectionOrder.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Notifications card's row order (#565), matching iOS
 * `HermexPushSettingsPage.pushSettings` (`HermexPushSettingsPage.swift:80-113`): the
 * "Tasks and Kanban" link sits directly after the preference toggles and BEFORE the
 * test-notification row — not after a divider at the bottom of the card.
 */
class HermesPushNotificationsSectionOrderTest {
    private val toggles = listOf(
        PreferenceToggle(Preference.Replies, "Reply Notifications", checked = true),
        PreferenceToggle(Preference.Subagents, "Subagent Notifications", checked = true),
        PreferenceToggle(Preference.Previews, "Show Previews", checked = true),
        PreferenceToggle(Preference.PresenceSuppression, "Quiet the Open Chat", checked = true),
    )

    private val paired = Snapshot(
        statusKey = "Notifications are on",
        tone = Tone.On,
        detail = Copy("For this device and the selected server."),
        relayHost = "relay.example.test",
        action = Button(
            labelKey = "Turn off notifications…",
            enabled = true,
            destructive = true,
            action = Action.ConfirmTurnOff,
        ),
        steps = emptyList(),
        testAction = Button(
            labelKey = "Send Test Notification",
            enabled = true,
            destructive = false,
            action = Action.SendTestNotification,
        ),
        preferences = Preferences.Editable(toggles),
    )

    /** The rendered labels of the rows the assertion cares about, in render order. */
    private fun rowLabels(snapshot: Snapshot, showAutomation: Boolean = true): List<String> =
        HermesPushNotificationsSectionOrder.items(snapshot, showAutomation).flatMap { item ->
            when (item) {
                Item.Preferences -> (snapshot.preferences as? Preferences.Editable)
                    ?.toggles?.map { it.titleKey } ?: emptyList()
                Item.Automation -> listOf(HermesPushNotificationsSectionOrder.AUTOMATION_KEY)
                Item.TestAction -> listOfNotNull(snapshot.testAction?.labelKey)
                else -> emptyList()
            }
        }

    @Test
    fun tasksAndKanbanSitsAfterTheTogglesAndBeforeSendTestNotification() {
        val labels = rowLabels(paired)
        val quiet = labels.indexOf("Quiet the Open Chat")
        val tasks = labels.indexOf("Tasks and Kanban")
        val sendTest = labels.indexOf("Send Test Notification")

        assertTrue("Quiet the Open Chat must be rendered: $labels", quiet >= 0)
        assertTrue("Tasks and Kanban must be rendered: $labels", tasks >= 0)
        assertTrue("Send Test Notification must be rendered: $labels", sendTest >= 0)
        assertTrue("Tasks and Kanban must come after Quiet the Open Chat: $labels", tasks > quiet)
        assertTrue("Tasks and Kanban must come before Send Test Notification: $labels", tasks < sendTest)
        assertEquals("Tasks and Kanban follows the toggles directly: $labels", quiet + 1, tasks)
    }

    @Test
    fun theRowIsPartOfTheSectionSoItPrecedesTheTurnOffAction() {
        val items = HermesPushNotificationsSectionOrder.items(paired)
        val tasks = items.indexOf(Item.Automation)
        assertTrue(tasks > items.indexOf(Item.Preferences))
        assertTrue(tasks < items.indexOf(Item.TestAction))
        assertTrue(tasks < items.indexOf(Item.Action))
    }

    @Test
    fun withoutPreferencesThereIsNoTasksAndKanbanRow() {
        val unpaired = paired.copy(preferences = null)
        assertFalse(Item.Automation in HermesPushNotificationsSectionOrder.items(unpaired))
        assertFalse("Tasks and Kanban" in rowLabels(unpaired))
    }

    @Test
    fun withoutTheAutomationCallbackTheRowIsNotRendered() {
        val items = HermesPushNotificationsSectionOrder.items(paired, showAutomation = false)
        assertFalse(Item.Automation in items)
        assertFalse("Tasks and Kanban" in rowLabels(paired, showAutomation = false))
    }

    @Test
    fun savingRowStaysAfterTasksAndKanbanLikeIos() {
        val saving = paired.copy(preferencesSaving = true)
        val items = HermesPushNotificationsSectionOrder.items(saving)
        val tasks = items.indexOf(Item.Automation)
        assertTrue(tasks >= 0)
        assertTrue(tasks < items.indexOf(Item.Saving))
        assertTrue(items.indexOf(Item.Saving) < items.indexOf(Item.TestAction))
    }
}
