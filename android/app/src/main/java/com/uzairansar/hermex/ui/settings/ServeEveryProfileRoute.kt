package com.uzairansar.hermex.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uzairansar.hermex.data.settings.HermesDuplicateBot
import com.uzairansar.hermex.data.settings.HermesMigrationPlan
import com.uzairansar.hermex.data.settings.ServeEveryProfileModel
import com.uzairansar.hermex.data.settings.ServeEveryProfileState
import com.uzairansar.hermex.ui.localization.localizedString
import kotlinx.coroutines.launch

/**
 * "Serve Every Profile": the guided fix for a Webapp that serves only one Profile (iOS
 * `ServeEveryProfileView`, `ServeEveryProfileView.swift:176-328`, #1611). Reads the host's
 * preflight, removes a duplicate bot credential from the Profile the user says shouldn't keep it,
 * then starts the migration after one confirmation, waits for the restarted gateway, and checks
 * that the Profile's chats open.
 */
@Composable
fun ServeEveryProfileRoute(
    model: ServeEveryProfileModel,
    onBack: () -> Unit,
    /** Queues the recovery chat on the served Profile; false when the draft couldn't be saved. */
    onAskAgent: (String) -> Boolean = { false },
) {
    val state by model.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirmingRemoval by rememberSaveable { mutableStateOf(false) }
    var confirmingMigration by rememberSaveable { mutableStateOf(false) }
    var recoveryFailure by remember { mutableStateOf(false) }

    LaunchedEffect(model) { model.reload() }

    HostPage(title = "Serve Every Profile", onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            when (val phase = state.phase) {
                ServeEveryProfileState.Phase.Loading -> HostCard {
                    Text(
                        localizedString("Reading the host’s plan…"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                is ServeEveryProfileState.Phase.Failed -> HostCard {
                    Text(phase.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { scope.launch { model.reload() } }) {
                        Text(localizedString("Try Again"))
                    }
                }
                is ServeEveryProfileState.Phase.Ready -> PlanSections(
                    plan = phase.plan,
                    state = state,
                    model = model,
                    onRemove = { confirmingRemoval = true },
                    onAsk = { blockers ->
                        val saved = onAskAgent(ServeEveryProfileModel.recoveryPrompt(state.profile, blockers))
                        if (!saved) recoveryFailure = true
                    },
                    onServe = { confirmingMigration = true },
                )
                is ServeEveryProfileState.Phase.Working -> HostCard {
                    Text(
                        when (phase.step) {
                            ServeEveryProfileState.Step.Removing ->
                                localizedString("Removing duplicate tokens…")
                            ServeEveryProfileState.Step.Restarting ->
                                localizedString("Restarting the gateway…")
                            ServeEveryProfileState.Step.Checking ->
                                localizedString("Checking %@…", state.profile.orEmpty())
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                ServeEveryProfileState.Phase.Served -> HostCard {
                    Text(
                        if (state.profile != null) {
                            localizedString("%@ opens on this Webapp.", state.profile)
                        } else {
                            localizedString("This Webapp serves every Profile.")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                ServeEveryProfileState.Phase.Unconfirmed -> HostCard {
                    Text(
                        if (state.profile != null) {
                            localizedString(
                                "%@ still doesn’t open here. The gateway may still be restarting.",
                                state.profile,
                            )
                        } else {
                            localizedString("The gateway doesn’t serve every Profile yet. It may still be restarting.")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = { scope.launch { model.reload() } }) {
                        Text(localizedString("Check Again"))
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmingRemoval) {
        AlertDialog(
            onDismissRequest = { confirmingRemoval = false },
            title = { Text(localizedString("Remove Duplicate Tokens")) },
            text = {
                Text(localizedString("The tokens stay on the host in the Profiles that keep them. Hermex never reads their values."))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingRemoval = false
                        scope.launch { model.removeDuplicates() }
                    },
                ) {
                    Text(localizedString("Remove Duplicate Tokens"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingRemoval = false }) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }

    if (confirmingMigration) {
        AlertDialog(
            onDismissRequest = { confirmingMigration = false },
            title = { Text(localizedString("Restart the gateway?")) },
            text = {
                Text(localizedString("Running work on every Profile stops, and bots go quiet until the gateway is back. Hermex reconnects when it is."))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingMigration = false
                        scope.launch { model.migrate() }
                    },
                ) {
                    Text(localizedString("Restart and Serve Every Profile"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingMigration = false }) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }

    if (recoveryFailure) {
        AlertDialog(
            onDismissRequest = { recoveryFailure = false },
            title = { Text(localizedString("Troubleshooting Can’t Open")) },
            text = { Text(localizedString("Hermex couldn’t save the text. Try again.")) },
            confirmButton = {
                TextButton(onClick = { recoveryFailure = false }) {
                    Text(localizedString("OK"))
                }
            },
        )
    }
}

@Composable
private fun PlanSections(
    plan: HermesMigrationPlan,
    state: ServeEveryProfileState,
    model: ServeEveryProfileModel,
    onRemove: () -> Unit,
    onAsk: (List<String>) -> Unit,
    onServe: () -> Unit,
) {
    plan.duplicateBots.forEach { bot ->
        HostSectionTitle(duplicateBotHeading(bot))
        HostCard {
            BotKeeperChoice(
                name = bot.keeper,
                selected = state.keeper(bot) == bot.keeper,
                onSelect = { model.keep(bot, bot.keeper) },
            )
            HostDivider()
            BotKeeperChoice(
                name = bot.other,
                selected = state.keeper(bot) == bot.other,
                onSelect = { model.keep(bot, bot.other) },
            )
        }
        HostFootnoteRaw(
            localizedString(
                "%@ answers on %@ today. Hermex removes %@ from %@.",
                bot.keeper,
                bot.platformName,
                formatAndList(bot.keys),
                state.loser(bot),
            ),
        )
    }
    if (plan.duplicateBots.isNotEmpty()) {
        HostCard {
            TextButton(onClick = onRemove) {
                Text(localizedString("Remove Duplicate Tokens"))
            }
        }
        HostFootnote("To keep both bots, give the other Profile its own token later in API Keys.")
    }
    if (plan.otherBlockers.isNotEmpty()) {
        HostSectionTitle("What blocks it")
        HostCard {
            plan.otherBlockers.forEachIndexed { index, blocker ->
                Text(
                    blocker,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
                if (index != plan.otherBlockers.lastIndex) HostDivider()
            }
            TextButton(onClick = { onAsk(plan.otherBlockers) }) {
                Text(localizedString("Ask the Agent on %@", ServeEveryProfileModel.SERVED_PROFILE))
            }
        }
        HostFootnoteRaw(
            localizedString(
                "Hermex can’t fix this from the phone. The agent on %@ can explain it and propose commands for you to run on the host. Hermex asks it not to read secrets or restart the gateway. Then check again.",
                ServeEveryProfileModel.SERVED_PROFILE,
            ),
        )
    }
    if (!plan.isBlocked) {
        HostCard {
            Text(
                localizedString("Nothing blocks it"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        HostSectionTitle("Before you start")
        HostCard {
            Text(
                localizedString("The gateway restarts. Running work on every Profile stops."),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                localizedString("Bots reconnect once it’s back."),
                style = MaterialTheme.typography.bodyMedium,
            )
            plan.movedListeners.forEach { notice ->
                Text(
                    notice,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
        }
        HostCard {
            TextButton(onClick = onServe) {
                Text(localizedString("Serve Every Profile…"))
            }
        }
    }
}

@Composable
private fun duplicateBotHeading(bot: HermesDuplicateBot): String =
    localizedString("%@ bot", bot.platformName)

@Composable
private fun BotKeeperChoice(
    name: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            name,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        if (selected) {
            Text(
                "✓",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** Swift `formatted(.list(type: .and))`: `A`, `A and B`, `A, B, and C`. */
private fun formatAndList(items: List<String>): String = when (items.size) {
    0 -> ""
    1 -> items[0]
    2 -> "${items[0]} and ${items[1]}"
    else -> items.dropLast(1).joinToString(", ") + ", and " + items.last()
}
