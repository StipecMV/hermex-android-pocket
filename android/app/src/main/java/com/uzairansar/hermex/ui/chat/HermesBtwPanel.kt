package com.uzairansar.hermex.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.uzairansar.hermex.R
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.theme.HermexSurfaceLevel
import com.uzairansar.hermex.ui.theme.hermexGlass

/**
 * The `/btw` card docked above the composer (iOS `HermesBtwCard` / `HermesBtwBar`,
 * `HermesBtwPanel.swift`, #1013). It shows the question, a static waiting line, then the
 * answer, or that the answer is unavailable. Expand opens it full screen; Close ends it.
 * A host request takes the clarification slot, so the panel collapses to one line there.
 */
@Composable
internal fun HermesBtwSlot(
    btw: HermesBtw,
    collapsed: Boolean,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (collapsed) {
        HermesBtwBar(btw = btw, onExpand = onExpand, onClose = onClose, modifier = modifier)
    } else {
        HermesBtwCard(btw = btw, onExpand = onExpand, onClose = onClose, modifier = modifier)
    }
}

@Composable
internal fun HermesBtwCard(
    btw: HermesBtw,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 560.dp)
            .hermexGlass(
                shape = RoundedCornerShape(16.dp),
                surfaceLevel = HermexSurfaceLevel.Floating,
            )
            .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp)
            .testTag("hermes_btw_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HermesBtwLabel()
            Spacer(Modifier.weight(1f))
            BtwCircleButton(
                iconRes = R.drawable.ic_hermex_expand_vertical,
                label = localizedString("Expand side question"),
                onClick = onExpand,
            )
            BtwCircleButton(
                iconRes = R.drawable.ic_hermex_xmark,
                label = localizedString("Close side question"),
                onClick = onClose,
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 300.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = btw.question,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            HermesBtwAnswer(state = btw.state, isFullScreen = false)
        }
    }
}

/**
 * The `/btw` card collapsed to one line while a host request takes the slot
 * (iOS `HermesBtwBar`): Expand opens the answer full screen.
 */
@Composable
internal fun HermesBtwBar(
    btw: HermesBtw,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val expandLabel = localizedString("Expand side question")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 560.dp)
            .hermexGlass(
                shape = RoundedCornerShape(16.dp),
                surfaceLevel = HermexSurfaceLevel.Floating,
            )
            .padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
            .testTag("hermes_btw_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clickable(onClickLabel = expandLabel, onClick = onExpand)
                .semantics {
                    contentDescription = expandLabel
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HermesBtwLabel()
            Text(
                text = btw.question,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Image(
                painter = painterResource(R.drawable.ic_hermex_expand_vertical),
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
            )
        }
        BtwCircleButton(
            iconRes = R.drawable.ic_hermex_xmark,
            label = localizedString("Close side question"),
            onClick = onClose,
        )
    }
}

/**
 * The `/btw` answer full screen (iOS `HermesBtwFullScreen`): Collapse returns to the card,
 * Close ends the question. The chat is hidden, so a running turn shows as a static pill.
 */
@Composable
internal fun HermesBtwFullScreen(
    btw: HermesBtw,
    sessionTitle: String,
    runStatus: ChatActiveRunStatusPresentation?,
    onCollapse: () -> Unit,
    onClose: () -> Unit,
) {
    Dialog(
        onDismissRequest = onCollapse,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .testTag("hermes_btw_fullscreen"),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BtwCircleButton(
                        iconRes = R.drawable.ic_hermex_chevron_down,
                        label = localizedString("Collapse side question"),
                        onClick = onCollapse,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = localizedString("Side question"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (sessionTitle.isNotBlank()) {
                            Text(
                                text = sessionTitle,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    BtwCircleButton(
                        iconRes = R.drawable.ic_hermex_xmark,
                        label = localizedString("Close side question"),
                        onClick = onClose,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .widthIn(max = 720.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                            .testTag("hermes_btw_fullscreen_body"),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = btw.question,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        HermesBtwAnswer(state = btw.state, isFullScreen = true)
                    }
                    if (runStatus != null) {
                        ChatActiveRunStatusPill(
                            presentation = runStatus,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HermesBtwLabel() {
    val sideQuestion = localizedString("Side question")
    Row(
        modifier = Modifier
            .clearAndSetSemantics { contentDescription = sideQuestion },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Image(
            painter = painterResource(R.drawable.ic_hermex_chat_bubbles),
            contentDescription = null,
            modifier = Modifier.size(12.dp),
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
        )
        Text(
            text = localizedString("Side question"),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BtwCircleButton(
    iconRes: Int,
    label: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            .clickable(onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = null,
            modifier = Modifier.size(12.dp),
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
        )
    }
}

/** The answer as the card and the full screen show it: waiting, the answer, or unavailable. */
@Composable
private fun HermesBtwAnswer(
    state: HermesBtwState,
    isFullScreen: Boolean,
) {
    when (state) {
        HermesBtwState.Waiting -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant),
                )
                Text(
                    text = localizedString("Answering from a snapshot of this chat"),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        is HermesBtwState.Answered -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.text.trim().isEmpty()) {
                    Text(
                        text = localizedString("No answer produced."),
                        style = if (isFullScreen) {
                            MaterialTheme.typography.bodyLarge
                        } else {
                            MaterialTheme.typography.bodyMedium
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    MarkdownText(markdown = state.text)
                }
                Text(
                    text = localizedString("From a snapshot · no tools"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HermesBtwState.Unavailable -> {
            Row(
                modifier = Modifier.semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_hermex_exclamation_triangle),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    colorFilter = ColorFilter.tint(Color(0xFFF59E0B)),
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = localizedString("Answer unavailable"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = localizedString("The stream reconnected without this answer. Ask again with /btw."),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
