package com.uzairansar.hermex.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.R
import com.uzairansar.hermex.ui.localization.localizedString
import java.util.Date
import kotlinx.coroutines.delay

private val PromptCacheLiveTint = Color(0xFFFF9800)
private val PromptCacheColdTint = Color(0xFF00BCD4)

/**
 * The prompt-cache countdown (iOS `PromptCacheTimeline`, `ContextWindowIndicatorView.swift:191-207`,
 * #1919): the badge steps once a minute and turns cold at the deadline. It sleeps until the
 * clock's next change instead of a periodic tick, and stops once cold.
 */
@Composable
internal fun rememberPromptCacheState(warmUntilMillis: Long?): PromptCacheState? {
    val clock = remember(warmUntilMillis) { warmUntilMillis?.let(::PromptCacheClock) }
    var tick by remember(warmUntilMillis) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(clock) {
        tick = System.currentTimeMillis()
        val activeClock = clock ?: return@LaunchedEffect
        while (true) {
            val next = activeClock.nextChangeAfter(maxOf(tick, System.currentTimeMillis())) ?: break
            val waitMillis = next - System.currentTimeMillis()
            if (waitMillis > 0) delay(waitMillis)
            tick = System.currentTimeMillis()
        }
    }
    return clock?.stateAt(maxOf(tick, System.currentTimeMillis()))
}

@Composable
internal fun promptCacheTimeLeft(state: PromptCacheState): String? = when (state) {
    is PromptCacheState.Live ->
        if (state.minutesLeft > 0) formatPromptCacheDuration(state.minutesLeft) else localizedString("<1m")
    PromptCacheState.Cold -> null
}

@Composable
internal fun promptCacheSpokenTimeLeft(state: PromptCacheState): String? = when (state) {
    is PromptCacheState.Live ->
        if (state.minutesLeft > 0) formatPromptCacheDuration(state.minutesLeft) else localizedString("less than a minute")
    PromptCacheState.Cold -> null
}

@Composable
internal fun promptCacheAccessibilityValue(state: PromptCacheState): String {
    val spoken = promptCacheSpokenTimeLeft(state)
    return if (spoken != null) {
        localizedString("Prompt cache, %@ left", spoken)
    } else {
        localizedString("Prompt cache cold")
    }
}

/** Narrow units like iOS `Duration.UnitsFormatStyle` with `.hours, .minutes` (2m, 1h 5m). */
internal fun formatPromptCacheDuration(minutes: Int): String {
    val hours = minutes / 60
    val remainingMinutes = minutes % 60
    return when {
        hours > 0 && remainingMinutes > 0 -> "${hours}h ${remainingMinutes}m"
        hours > 0 -> "${hours}h"
        else -> "${remainingMinutes}m"
    }
}

/** The composer's model-label badge: flame + time left (iOS `PromptCacheTimerLabel`, #1919). */
@Composable
internal fun PromptCacheTimerLabel(
    state: PromptCacheState,
    modifier: Modifier = Modifier,
) {
    val live = state is PromptCacheState.Live
    val description = promptCacheAccessibilityValue(state)
    Row(
        modifier = modifier.semantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(if (live) R.drawable.ic_hermex_flame else R.drawable.ic_hermex_snowflake),
            contentDescription = null,
            tint = if (live) PromptCacheLiveTint else PromptCacheColdTint,
            modifier = Modifier.size(12.dp),
        )
        promptCacheTimeLeft(state)?.let { timeLeft ->
            Spacer(Modifier.width(2.dp))
            Text(
                text = timeLeft,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** The chat-settings row: Prompt Cache + Until HH:mm / next message + time left or Cold (#1919). */
@Composable
internal fun PromptCacheSettingsRow(
    clock: PromptCacheClock,
    state: PromptCacheState,
    modifier: Modifier = Modifier,
) {
    val live = state is PromptCacheState.Live
    val timeLeft = promptCacheTimeLeft(state) ?: localizedString("Cold")
    val spokenTimeLeft = promptCacheSpokenTimeLeft(state) ?: localizedString("Cold")
    val subtitle = if (live) {
        val formatter = android.text.format.DateFormat.getTimeFormat(androidx.compose.ui.platform.LocalContext.current)
        localizedString("Until %@", formatter.format(Date(clock.warmUntilMillis)))
    } else {
        localizedString("Next message re-processes the full prompt")
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(if (live) R.drawable.ic_hermex_flame else R.drawable.ic_hermex_snowflake),
            contentDescription = null,
            tint = if (live) PromptCacheLiveTint else PromptCacheColdTint,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = localizedString("Prompt Cache"),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        Text(
            text = timeLeft,
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Medium,
            modifier = Modifier.semantics {
                contentDescription = spokenTimeLeft
            },
        )
    }
}
