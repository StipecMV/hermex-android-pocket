package com.uzairansar.hermex.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.R
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.theme.HermexTheme

/**
 * Configures one Bot widget: the bots it shows, in slot order — the Android twin of iOS
 * `BotWidgetConfigurationIntent`'s picker. Launched when the widget is placed and again from the
 * launcher's Edit (`reconfigurable`) menu. It reads only the app's snapshot, so it answers without
 * a network or Keystore call; a widget whose snapshot is empty shows no choices until the Bots
 * inbox has been opened once.
 */
class BotWidgetConfigActivity : ComponentActivity() {
    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appWidgetId = intent
            ?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(RESULT_CANCELED, resultIntent())
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val store = BotWidgetConfigStore(this)
        val snapshot = BotWidgetSnapshotFile(filesDir).read()
        val slotCount = slotCountFor(appWidgetId)
        val choices = snapshot.servers.flatMap { server ->
            server.bots.map { bot ->
                BotWidgetChoice(
                    entityId = BotWidgetDestination(server.serverKey, bot.profile).entityId,
                    title = bot.title,
                    serverTitle = server.title,
                )
            }
        }
        val configured = store.slots(appWidgetId).filter { id -> choices.any { it.entityId == id } }

        setContent {
            HermexTheme {
                BotWidgetConfigScreen(
                    choices = choices,
                    slotCount = slotCount,
                    initial = configured,
                    onCancel = { finish() },
                    onSave = { selected ->
                        store.save(appWidgetId, selected)
                        BotWidgetProvider.requestUpdate(this)
                        setResult(RESULT_OK, resultIntent())
                        finish()
                    },
                )
            }
        }
    }

    private fun slotCountFor(id: Int): Int = runCatching {
        val options = AppWidgetManager.getInstance(this).getAppWidgetOptions(id)
        BotWidgetSlots.count(
            widthDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
            heightDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT),
        )
    }.getOrDefault(BotWidgetSlots.Small)

    private fun resultIntent(): Intent =
        Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
}

private data class BotWidgetChoice(val entityId: String, val title: String, val serverTitle: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BotWidgetConfigScreen(
    choices: List<BotWidgetChoice>,
    slotCount: Int,
    initial: List<String>,
    onCancel: () -> Unit,
    onSave: (List<String>) -> Unit,
) {
    var selected by remember { mutableStateOf(initial) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(localizedString("Choose Bot")) },
                actions = {
                    TextButton(onClick = onCancel) { Text(localizedString("Cancel")) }
                    TextButton(
                        onClick = { onSave(selected) },
                        enabled = selected.size <= slotCount,
                    ) { Text(localizedString("Save")) }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
        ) {
            if (choices.isEmpty()) return@Column
            Text(
                text = localizedString("%@, opens chat").replace("%@", localizedString("Bot")),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            LazyColumn(Modifier.fillMaxWidth()) {
                items(choices, key = { it.entityId }) { choice ->
                    val isChosen = choice.entityId in selected
                    val canChoose = isChosen || selected.size < slotCount
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = canChoose) {
                                selected = if (isChosen) {
                                    selected - choice.entityId
                                } else {
                                    selected + choice.entityId
                                }
                            }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Checkbox(
                            checked = isChosen,
                            enabled = canChoose,
                            onCheckedChange = { checked ->
                                selected = if (checked) {
                                    selected + choice.entityId
                                } else {
                                    selected - choice.entityId
                                }
                            },
                        )
                        Column(Modifier.weight(1f)) {
                            Text(choice.title, style = MaterialTheme.typography.bodyLarge)
                            if (choices.any { it.serverTitle != choice.serverTitle }) {
                                Text(
                                    text = choice.serverTitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
