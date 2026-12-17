package com.uzairansar.hermex.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uzairansar.hermex.data.settings.PluginsModel
import com.uzairansar.hermex.data.settings.PluginsState
import com.uzairansar.hermex.push.HermexPushPlugin
import com.uzairansar.hermex.ui.localization.localizedString

/**
 * Settings -> Notifications -> Tasks and Kanban (#1837, iOS `HermexPushAutomationPage`).
 * Opens hermex-push's own host settings (`notify_cron` / `notify_kanban`); a plugin older
 * than the schema keeps its task rows but says to update hermex-push on the host.
 */
@Composable
fun HermesPushAutomationRoute(
    model: PluginsModel,
    onBack: () -> Unit,
    onOpenScreen: (String) -> Unit = {},
    onOpenNotifications: () -> Unit = {},
) {
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(model) { model.load() }
    val profile = state.profile
    val plugin = state.plugins.firstOrNull { it.key == HermexPushPlugin.NAME }
    if (profile == null) {
        HostPage(title = localizedString("Tasks and Kanban"), onBack = onBack) {
            when (val status = state.status) {
                is PluginsState.Status.Failed -> HostEmptyState(title = "Couldn't Load Plugins")
                else -> Text(localizedString("Loading"), color = MaterialTheme.colorScheme.secondary)
            }
        }
        return
    }
    if (state.status is PluginsState.Status.Loaded && plugin != null &&
        plugin.settings.none { it.key == "notify_cron" }
    ) {
        HostPage(title = localizedString("Tasks and Kanban"), onBack = onBack) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    localizedString("Update hermex-push"),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    localizedString("Update hermex-push on the host to choose which Tasks and Kanban runs notify you."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
                TextButton(onClick = { onBack() }) { Text(localizedString("Done")) }
            }
        }
        return
    }
    PluginDetailPage(
        pluginKey = HermexPushPlugin.NAME,
        model = model,
        profile = profile,
        onBack = onBack,
        onOpenScreen = onOpenScreen,
        onOpenNotifications = onOpenNotifications,
    )
}
