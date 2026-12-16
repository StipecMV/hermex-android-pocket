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
import com.uzairansar.hermex.ui.theme.HermexPillButton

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
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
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
        snapshot.relayHost?.let { host ->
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
        when (val preferences = snapshot.preferences) {
            is Preferences.Editable -> {
                preferences.toggles.forEach { toggle ->
                    PreferenceToggleRow(
                        titleKey = toggle.titleKey,
                        checked = toggle.checked,
                        enabled = !snapshot.preferencesSaving,
                        onCheckedChange = { checked -> onPreferenceChanged(toggle.preference, checked) },
                    )
                }
                Text(
                    text = localizedString(preferences.footnoteKey),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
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
        if (snapshot.preferencesSaving) {
            Text(
                text = localizedString(HermesPushNotificationsPolicy.SAVING_KEY),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        snapshot.preferencesFailure?.let { failure ->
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
        Text(
            text = resolve(snapshot.detail),
            style = MaterialTheme.typography.bodySmall,
            color = if (snapshot.tone == Tone.Error) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.secondary
            },
        )
        if (snapshot.steps.isNotEmpty()) {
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
        snapshot.testAction?.let { button ->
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
            Text(
                text = localizedString("Reaches every paired iPhone; doesn’t test your host."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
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
        snapshot.action?.let { button ->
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
        snapshot.dialog?.let { dialog ->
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
