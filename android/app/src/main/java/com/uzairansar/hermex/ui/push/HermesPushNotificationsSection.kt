package com.uzairansar.hermex.ui.push

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.localization.localizedStringFormat
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Action
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Preference
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Preferences
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Snapshot
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.StepState
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.TestStatus
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Copy
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Tone
import com.uzairansar.hermex.ui.settings.SettingsActionRow
import com.uzairansar.hermex.ui.theme.HermexPillButton

/**
 * The section's rows in render order (#565), mirroring iOS
 * `HermexPushSettingsPage.pushSettings` (`HermexPushSettingsPage.swift:80-113`): status,
 * Relay, the preference surface, the "Tasks and Kanban" link directly after the toggles
 * and before the test-notification row, then the detail, the steps, Send Test
 * Notification, Turn off and any dialog. A pure list so a JVM test can lock the order.
 */
internal object HermesPushNotificationsSectionOrder {
    /** The label key of the Tasks-and-Kanban row (iOS `NavigationLink("Tasks and Kanban")`). */
    const val AUTOMATION_KEY = "Tasks and Kanban"

    enum class Item {
        Status, Relay, Preferences, Automation, Saving, PreferencesFailure, Detail, Steps,
        TestAction, Action, Dialog,
    }

    fun items(snapshot: Snapshot, showAutomation: Boolean = true): List<Item> = buildList {
        add(Item.Status)
        if (snapshot.relayHost != null) add(Item.Relay)
        if (snapshot.preferences != null) add(Item.Preferences)
        if (showAutomation && snapshot.preferences != null) add(Item.Automation)
        if (snapshot.preferencesSaving) add(Item.Saving)
        if (snapshot.preferencesFailure != null) add(Item.PreferencesFailure)
        add(Item.Detail)
        if (snapshot.steps.isNotEmpty()) add(Item.Steps)
        if (snapshot.testAction != null) add(Item.TestAction)
        if (snapshot.action != null) add(Item.Action)
        if (snapshot.dialog != null) add(Item.Dialog)
    }
}

/**
 * The push row of the connection screen (iOS `HermexPushSectionView`, `f4b4f147`) as a pure
 * rendering of [HermesPushNotificationsPolicy.Snapshot]. There is no `when` over the pairing
 * state here: the policy already answered what to say, which button exists and what it does.
 * The view only forwards the snapshot's action back.
 */
@Composable
fun HermesPushNotificationsSection(
    snapshot: Snapshot,
    onAction: (Action) -> Unit,
    onDismissDialog: () -> Unit,
    onPreferenceChanged: (Preference, Boolean) -> Unit = { _, _ -> },
    onOpenAutomation: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HermesPushNotificationsSectionOrder
            .items(snapshot, showAutomation = onOpenAutomation != null)
            .forEach { item ->
                when (item) {
                    HermesPushNotificationsSectionOrder.Item.Status -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(toneColor(snapshot.tone), CircleShape),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = localizedString(snapshot.statusKey),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = toneColor(snapshot.tone),
                        )
                    }
                    HermesPushNotificationsSectionOrder.Item.Relay -> snapshot.relayHost?.let { host ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = localizedString("Relay"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = host,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    HermesPushNotificationsSectionOrder.Item.Preferences -> when (val preferences = snapshot.preferences) {
                        is Preferences.Editable -> {
                            preferences.toggles.forEach { toggle ->
                                PreferenceToggleRow(
                                    titleKey = toggle.titleKey,
                                    checked = toggle.checked,
                                    enabled = !snapshot.preferencesSaving,
                                    onCheckedChange = { checked -> onPreferenceChanged(toggle.preference, checked) },
                                )
                            }
                        }
                        is Preferences.PendingSync -> {
                            Text(
                                text = localizedString(preferences.messageKey),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            HermexPillButton(
                                label = localizedString(preferences.retry.labelKey),
                                onClick = { onAction(preferences.retry.action) },
                                enabled = preferences.retry.enabled && !snapshot.preferencesSaving,
                                filled = false,
                                modifier = Modifier.padding(top = 2.dp),
                                outlinedContentColor = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        null -> Unit
                    }
                    // iOS `HermexPushSettingsPage.swift:96-102`: the Tasks-and-Kanban link sits
                    // right after the preference toggles and before the test-notification row (#565).
                    HermesPushNotificationsSectionOrder.Item.Automation -> onOpenAutomation?.let { open ->
                        SettingsActionRow(
                            label = HermesPushNotificationsSectionOrder.AUTOMATION_KEY,
                            value = "",
                            onClick = open,
                        )
                    }
                    HermesPushNotificationsSectionOrder.Item.Saving -> if (snapshot.preferencesSaving) {
                        Text(
                            text = localizedString(HermesPushNotificationsPolicy.SAVING_KEY),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    HermesPushNotificationsSectionOrder.Item.PreferencesFailure -> snapshot.preferencesFailure?.let { failure ->
                        Text(
                            text = localizedString(failure.titleKey),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            text = localizedString(failure.messageKey),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    HermesPushNotificationsSectionOrder.Item.Detail -> Text(
                        text = resolve(snapshot.detail),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (snapshot.tone == Tone.Error) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.secondary
                        },
                    )
                    HermesPushNotificationsSectionOrder.Item.Steps -> if (snapshot.steps.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            snapshot.steps.forEach { step ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .background(stepColor(step.state), CircleShape),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = localizedString(step.titleKey),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (step.state == StepState.Running) {
                                            FontWeight.SemiBold
                                        } else {
                                            FontWeight.Normal
                                        },
                                        color = if (step.state == StepState.Waiting) {
                                            MaterialTheme.colorScheme.secondary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                    )
                                }
                            }
                        }
                    }
                    HermesPushNotificationsSectionOrder.Item.TestAction -> snapshot.testAction?.let { button ->
                        HermexPillButton(
                            label = if (snapshot.testStatus == TestStatus.Sending) {
                                localizedString("Sending…")
                            } else {
                                localizedString(button.labelKey)
                            },
                            onClick = { onAction(button.action) },
                            enabled = button.enabled && snapshot.testStatus != TestStatus.Sending,
                            filled = false,
                            modifier = Modifier.padding(top = 2.dp),
                            outlinedContentColor = MaterialTheme.colorScheme.onSurface,
                        )
                        when (val status = snapshot.testStatus) {
                            TestStatus.Sending -> Unit
                            TestStatus.Delivered -> Text(
                                text = localizedString("Sent. It should arrive in a few seconds."),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            is TestStatus.Failed -> {
                                Text(
                                    text = localizedString(status.titleKey),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                Text(
                                    text = resolve(status.message),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            null -> Unit
                        }
                    }
                    HermesPushNotificationsSectionOrder.Item.Action -> snapshot.action?.let { button ->
                        HermexPillButton(
                            label = localizedString(button.labelKey),
                            onClick = { onAction(button.action) },
                            enabled = button.enabled,
                            filled = !button.destructive,
                            modifier = Modifier.padding(top = 2.dp),
                            outlinedContentColor = if (button.destructive) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                    HermesPushNotificationsSectionOrder.Item.Dialog -> snapshot.dialog?.let { dialog ->
                        AlertDialog(
                            onDismissRequest = onDismissDialog,
                            title = { Text(localizedString(dialog.titleKey)) },
                            text = { Text(localizedString(dialog.messageKey)) },
                            confirmButton = {
                                TextButton(onClick = { onAction(dialog.confirmAction) }) {
                                    Text(
                                        text = localizedString(dialog.confirmKey),
                                        color = if (dialog.destructive) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        },
                                    )
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = onDismissDialog) {
                                    Text(localizedString("Cancel"))
                                }
                            },
                        )
                    }
                }
            }
    }
}

/**
 * One device-preference switch (iOS `preferenceToggle`): the row toggles and the switch
 * mirrors it; disabled while a write is in flight so a second tap cannot race the first.
 */
@Composable
private fun PreferenceToggleRow(
    titleKey: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = localizedString(titleKey),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Color(0xFF34C759),
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                uncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            ),
        )
    }
}

@Composable
private fun resolve(text: Copy): String =
    if (text.arguments.isEmpty()) {
        localizedString(text.key)
    } else {
        localizedStringFormat(text.key, *text.arguments.toTypedArray())
    }

@Composable
private fun toneColor(tone: Tone): Color = when (tone) {
    Tone.On -> MaterialTheme.colorScheme.primary
    Tone.Warning -> MaterialTheme.colorScheme.tertiary
    Tone.Error -> MaterialTheme.colorScheme.error
    Tone.Neutral -> MaterialTheme.colorScheme.secondary
}

@Composable
private fun stepColor(state: StepState): Color = when (state) {
    StepState.Done, StepState.Running -> MaterialTheme.colorScheme.primary
    StepState.Failed -> MaterialTheme.colorScheme.error
    StepState.Waiting -> MaterialTheme.colorScheme.outline
}
