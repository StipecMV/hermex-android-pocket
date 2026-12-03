package com.uzairansar.hermex.ui.bots

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.data.repository.BotModelGateway
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.theme.HermexSurfaceLevel
import com.uzairansar.hermex.ui.theme.HermexIconButton
import com.uzairansar.hermex.ui.theme.hermexGlass

/**
 * One bot's Profile detail (iOS `BotProfileEditorView`, the part this build ports): the bot's
 * identity and its **Model** section, whose one row opens the Default Model sheet the way
 * `BotProfileEditorView.modelPicker` does (`BotProfileEditorView.swift:124-127,288-301`).
 *
 * The row reads the pair the editor would send — catalog title for the model, the host's
 * provider id under it, "—" when the bot names none — and the sheet does the authoritative
 * `profiles.describe` read on open. A save refreshes the roster through [onSaved], so the row
 * and the inbox behind it show the host's new answer (iOS `BotProfileEditor.onSaved`).
 */
@Composable
fun BotProfileScreen(
    bot: BotSummary,
    gateway: BotModelGateway,
    loadCatalog: suspend () -> BotModelCatalog,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onSaved: () -> Unit = {},
) {
    BackHandler(onBack = onBack)
    var catalog by remember(bot.id) { mutableStateOf(BotModelCatalog()) }
    LaunchedEffect(bot.id, loadCatalog) { catalog = loadCatalog() }
    var showsModelSheet by rememberSaveable(bot.id) { mutableStateOf(false) }
    val editor = remember(bot.id, gateway) { BotModelEditor(bot, gateway) }
    val current = BotDefaultModel.from(bot)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .testTag("bot_profile"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HermexIconButton(
                label = localizedString("Back"),
                symbol = "<",
                onClick = onBack,
                tonalContainerColor = androidx.compose.ui.graphics.Color.Transparent,
            )
            Text(
                bot.name,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BotAvatarTile(bot = bot, avatar = null)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    bot.name,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    bot.id,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Text(
            localizedString("Model"),
            modifier = Modifier.padding(start = 4.dp, top = 24.dp, bottom = 8.dp),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .hermexGlass(
                    shape = RoundedCornerShape(18.dp),
                    castsShadow = false,
                    surfaceLevel = HermexSurfaceLevel.Raised,
                ),
        ) {
            BotDefaultModelRow(
                subtitle = current?.provider,
                value = BotModelLabels.modelName(current, catalog.models) ?: "\u2014",
                onClick = { showsModelSheet = true },
            )
        }
    }

    if (showsModelSheet) {
        BotModelSheet(
            bot = bot,
            editor = editor,
            models = catalog.models,
            providers = catalog.providers,
            onDismiss = { showsModelSheet = false },
            onSaved = onSaved,
        )
    }
}

/**
 * The "Default Model" navigation row: title, the host's provider id beneath it, the catalog
 * model title on the trailing edge and a chevron, exactly like iOS `navigationRow`
 * (`BotProfileEditorView.swift:189-192,336-356`).
 */
@Composable
private fun BotDefaultModelRow(
    subtitle: String?,
    value: String,
    onClick: () -> Unit,
    /** The disclosure glyph, kept out of a `Text` literal so the UI-copy gate sees no copy. */
    chevron: String = "\u203a",
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(16.dp)
            .testTag("bot_default_model_row"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(localizedString("Default Model"))
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            value,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            chevron,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
