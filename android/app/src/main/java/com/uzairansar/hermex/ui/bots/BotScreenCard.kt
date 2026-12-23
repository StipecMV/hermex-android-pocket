package com.uzairansar.hermex.ui.bots

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.core.model.ToolCall
import com.uzairansar.hermex.ui.localization.localizedString

/**
 * Whether a bot chat's turn is using the bot's Screen (iOS `BotScreenUse`,
 * `BotScreenCard.swift:3-8`, #566 S3/S7).
 */
enum class BotScreenUse {
    /** A live `computer_use` tool call is running in the current turn. */
    Active,

    /** The turn that used `computer_use` finished; the card still opens the Screen. */
    Ended,
    ;

    companion object {
        const val TOOL_NAME = "computer_use"

        /** True when [tool] is the `computer_use` tool (iOS `tool.name == BotScreenUse.toolName`). */
        fun isComputerUse(tool: ToolCall): Boolean =
            (tool.name ?: tool.function?.name)?.trim() == TOOL_NAME
    }
}

/**
 * The bot chat's Screen entry card (iOS `BotScreenCard`, `BotScreenCard.swift:86-130`): shows
 * that the bot is using or used its Screen and offers Open and Take Over. Only drawn while the
 * per-server Bot Screen setting is on and a Screen route can open ([open] non-null).
 */
@Composable
fun BotScreenCard(
    use: BotScreenUse,
    onOpen: () -> Unit,
    onTakeOver: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = use == BotScreenUse.Active
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(15.dp))
            .padding(12.dp)
            .testTag("bot_screen_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Image(
                painter = painterResource(com.uzairansar.hermex.R.drawable.ic_lucide_columns_3),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                colorFilter = ColorFilter.tint(
                    if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
            Text(
                text = if (active) localizedString("Using its screen") else localizedString("Used its screen"),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = onOpen, modifier = Modifier.testTag("bot_screen_open")) {
                Text(localizedString("Open"))
            }
            Button(onClick = onTakeOver, modifier = Modifier.testTag("bot_screen_take_over")) {
                Text(localizedString("Take Over"))
            }
        }
    }
}
