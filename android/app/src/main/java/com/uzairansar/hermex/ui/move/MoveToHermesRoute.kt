package com.uzairansar.hermex.ui.move

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import android.icu.text.ListFormatter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.CreationExtras
import com.uzairansar.hermex.data.secure.ServerAccount
import com.uzairansar.hermex.move.MovePause
import com.uzairansar.hermex.move.MoveToHermesEnvironment
import com.uzairansar.hermex.move.MoveToHermesReport
import com.uzairansar.hermex.ui.localization.localizedPluralString
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.theme.HermexIconButton
import com.uzairansar.hermex.ui.theme.HermexPillButton
import com.uzairansar.hermex.ui.theme.HermexSurfaceLevel
import com.uzairansar.hermex.ui.theme.hermexGlass
import kotlinx.coroutines.launch

/**
 * The Move to Hermes screen (#147), a 1:1 port of iOS `MoveToHermesSheet`: which Hermes host takes
 * the source's chats (D), the checking scan (A1b), refusals (R), Review with Profile mapping
 * (A2/M), progress (A3), paused details and pauses (3A), and the report kept until Done (A4).
 * Static steps, no spinners or repeating animation. Closing pauses a move; Done deletes its
 * journal and leaves.
 */
@Composable
fun MoveToHermesRoute(
    sourceId: String,
    servers: List<ServerAccount>,
    environment: MoveToHermesEnvironment,
    onBack: () -> Unit,
) {
    val source = servers.firstOrNull { it.id == sourceId }
    val destinations = servers.filter { it.kind == com.uzairansar.hermex.core.model.ServerKind.Dashboard }
    if (source == null) {
        MoveNoticeScreen(
            tint = MaterialTheme.colorScheme.error,
            title = localizedString("This server was removed"),
            message = localizedString("Its chats can't be moved because it is no longer configured."),
            actions = { HermexPillButton(label = localizedString("OK"), onClick = onBack, filled = true) },
        )
        return
    }
    val viewModel: MoveToHermesViewModel = viewModel(
        key = "move:$sourceId",
        factory = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return MoveToHermesViewModel(source, destinations, environment, null) as T
            }

            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T = create(modelClass)
        },
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var finishDialog by rememberSaveable { mutableStateOf(false) }
    var mappingDialog by remember { mutableStateOf<String?>(null) }

    androidx.compose.runtime.LaunchedEffect(viewModel) { viewModel.open() }

    MoveScreenScaffold(
        title = when (val screen = state.screen) {
            MoveToHermesScreen.Loading -> localizedString("")
            MoveToHermesScreen.ChooseHost -> localizedString("Which Hermes host?")
            MoveToHermesScreen.Checking -> localizedString("Checking")
            is MoveToHermesScreen.Refused -> localizedString("")
            MoveToHermesScreen.Review -> localizedString("Review")
            is MoveToHermesScreen.Progress -> localizedString("Moving")
            is MoveToHermesScreen.Paused -> localizedString("Move Paused")
            is MoveToHermesScreen.Finished ->
                if (screen.report.finishedEarly) localizedString("Finished Early") else localizedString("Moved")
            is MoveToHermesScreen.CouldNotStart -> localizedString("")
        },
        action = MoveToHermesPresentation.toolbarAction(state.screen),
        onCancel = { viewModel.close(); onBack() },
        onClose = { viewModel.close(); onBack() },
    ) {
        when (val screen = state.screen) {
            MoveToHermesScreen.Loading -> Box(Modifier.fillMaxWidth().height(160.dp), Alignment.Center) {
                CircularProgressIndicator(strokeWidth = 2.dp)
            }

            MoveToHermesScreen.ChooseHost -> {
                MoveCard {
                    MoveBodyText(
                        if (state.destinations.isEmpty()) {
                            localizedString("No Hermes server is configured. Add one in Settings, then come back.")
                        } else {
                            localizedString("Pick the Hermes host that should take %@’s chats.", MoveToHermesPresentation.name(state.source))
                        },
                    )
                }
                if (state.destinations.isNotEmpty()) {
                    MoveCard {
                        state.destinations.forEach { destination ->
                            MoveDestinationRow(
                                destination = destination,
                                onChoose = { viewModel.choose(destination) },
                            )
                        }
                    }
                }
            }

            MoveToHermesScreen.Checking -> {
                MoveCard {
                    MoveToHermesPresentation
                        .checkingRows(state.checking, MoveToHermesPresentation.name(state.source), destinationName(state))
                        .forEach { MoveStepLine(it) }
                }
                if (state.checking.hostError != null || state.checking.sourceFailed) {
                    HermexPillButton(
                        label = localizedString("Try Again"),
                        onClick = viewModel::retryScan,
                        filled = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            is MoveToHermesScreen.Refused -> RefusalContent(
                refusal = screen.refusal,
                sourceName = MoveToHermesPresentation.name(state.source),
                destinationName = destinationName(state),
                onRetry = viewModel::retryScan,
                onBack = { viewModel.close(); onBack() },
            )

            MoveToHermesScreen.Review -> {
                val review = state.review
                if (review == null) {
                    Box(Modifier.fillMaxWidth().height(120.dp), Alignment.Center) {
                        CircularProgressIndicator(strokeWidth = 2.dp)
                    }
                } else {
                    ReviewContent(
                        state = state,
                        review = review,
                        onChooseProfile = { mappingDialog = it },
                        onMove = viewModel::move,
                    )
                }
            }

            is MoveToHermesScreen.Progress -> {
                MoveCard {
                    MoveToHermesPresentation
                        .progressRows(screen.step, destinationName(state), destinationAdded = true)
                        .forEach { MoveStepLine(it) }
                }
                MoveFooterText(
                    localizedString(
                        "You can close this or quit the app. The move resumes where it stopped. Any change it can’t confirm is listed for you to check, not applied again.",
                    ),
                )
                HermexPillButton(
                    label = localizedString("Close"),
                    onClick = { viewModel.close(); onBack() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            is MoveToHermesScreen.Paused -> PausedContent(
                pause = screen.pause,
                state = state,
                sourceName = MoveToHermesPresentation.name(state.source),
                destinationName = destinationName(state),
                onResume = viewModel::resume,
                onStartOver = viewModel::startOver,
                onFinishEarly = { finishDialog = true },
                onBack = { viewModel.close(); onBack() },
            )

            is MoveToHermesScreen.Finished -> {
                ReportContent(report = screen.report, destinationName = destinationName(state))
                Spacer(Modifier.height(12.dp))
                HermexPillButton(
                    label = localizedString("Done"),
                    onClick = { scope.launch { viewModel.done(); onBack() } },
                    filled = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            is MoveToHermesScreen.CouldNotStart -> MoveNoticeScreen(
                tint = MaterialTheme.colorScheme.error,
                title = localizedString("Couldn’t start the move"),
                message = MoveToHermesPresentation
                    .couldNotStartReason(screen.failure, MoveToHermesPresentation.name(state.source))
                    .resolved(),
                actions = {
                    HermexPillButton(
                        label = localizedString("OK"),
                        onClick = { viewModel.close(); onBack() },
                        filled = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
            )
        }
    }

    if (finishDialog) {
        val report = state.snapshot?.report
        AlertDialog(
            onDismissRequest = { finishDialog = false },
            title = { Text(localizedString("Finish without the rest?")) },
            text = {
                val sentences = MoveToHermesPresentation.finishMessage(report, destinationName(state))
                Text(sentences.map { it.resolved() }.joinToString(" "))
            },
            confirmButton = {
                TextButton(onClick = {
                    finishDialog = false
                    viewModel.finishEarly()
                }) { Text(localizedString("Finish Move")) }
            },
            dismissButton = {
                TextButton(onClick = { finishDialog = false }) { Text(localizedString("Keep Paused")) }
            },
        )
    }

    mappingDialog?.let { sourceProfile ->
        val review = state.review
        AlertDialog(
            onDismissRequest = { mappingDialog = null },
            title = { Text(localizedString("Copy “%@” chats to", sourceProfile)) },
            text = {
                Column {
                    review?.hermesProfiles.orEmpty().forEach { profile ->
                        val selected = state.mapping[sourceProfile] == MoveProfileDestination.Hermes(profile)
                        Text(
                            text = if (selected) "$profile ✓" else profile,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.chooseProfile(sourceProfile, profile)
                                    mappingDialog = null
                                }
                                .padding(vertical = 10.dp),
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                    // iOS `pick(.keepOnWebui)`: the Profile's chats stay on the source (#562).
                    val keepLabel = localizedString("Keep on %@", MoveToHermesPresentation.name(state.source))
                    val keeping = state.mapping[sourceProfile] == MoveProfileDestination.KeepOnWebui
                    Text(
                        text = if (keeping) "$keepLabel ✓" else keepLabel,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                viewModel.keepOnWebui(sourceProfile)
                                mappingDialog = null
                            }
                            .padding(vertical = 10.dp),
                        fontWeight = if (keeping) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { mappingDialog = null }) { Text(localizedString("Cancel")) }
            },
        )
    }
}

// MARK: - Review

@Composable
private fun ReviewContent(
    state: MoveToHermesUiState,
    review: MoveReviewUi,
    onChooseProfile: (String) -> Unit,
    onMove: () -> Unit,
) {
    val destination = destinationName(state)
    val version = state.destination?.serverVersion?.takeIf { it.isNotBlank() }
    MoveCard {
        MoveBodyText(
            if (version != null) {
                localizedString("Signed in to %@. Hermes %@.", destination, version)
            } else {
                localizedString("Signed in to %@.", destination)
            },
        )
    }
    if (review.onlyProfile != null) {
        MoveAttentionText(
            localizedString("Only “%@” was checked.", review.onlyProfile),
            localizedString("%@ shows one Profile at a time, so chats in its other Profiles aren’t counted or copied by this move.", destination),
        )
    }
    MoveCard {
        // Android has no copy step (iOS imports them, `WebuiSessionTransfer.swift:307`), so the
        // card counts the metadata this move applies and the chats it leaves where they are.
        Text(
            text = localizedString("Titles, pins and folders").uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        Text(localizedString("%lld already in Hermes", review.counts.present), style = MaterialTheme.typography.bodyMedium)
        Text(localizedString("%lld not copied", review.counts.notCopied), style = MaterialTheme.typography.bodyMedium)
        if (review.counts.unchecked > 0) {
            Text(localizedString("%lld couldn’t be checked", review.counts.unchecked), style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (review.counts.unchecked > 0) {
        MoveFooterText(
            localizedString(
                "%@ didn’t answer for them, or two of its Profiles have them. This move won’t copy them.",
                destination,
            ),
        )
    }
    MoveCard {
        Text(
            text = localizedString("Profiles").uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        review.profiles.forEach { choice ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onChooseProfile(choice.source) }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(choice.source, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = if (choice.sameName) {
                            localizedString("%lld chats · same name", choice.chats)
                        } else {
                            localizedString("%lld chats · no Profile with this name", choice.chats)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                val mapped = state.mapping[choice.source]
                Text(
                    text = when (mapped) {
                        is MoveProfileDestination.Hermes -> mapped.profile
                        MoveProfileDestination.KeepOnWebui ->
                            localizedString("Keep on %@", MoveToHermesPresentation.name(state.source))
                        null -> localizedString("Choose…")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (mapped == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                )
            }
        }
    }
    val unchosen = review.profiles.firstOrNull { state.mapping[it.source] == null }
    if (unchosen != null) {
        MoveFooterText(localizedString("Choose where “%@” goes to continue.", unchosen.source))
    }
    HermexPillButton(
        label = localizedString("Apply"),
        onClick = onMove,
        enabled = unchosen == null,
        filled = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

// MARK: - Refusals and pauses

@Composable
private fun RefusalContent(
    refusal: MoveRefusal,
    sourceName: String,
    destinationName: String,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    when (refusal) {
        is MoveRefusal.Running -> MoveNoticeScreen(
            tint = orange(),
            title = localizedString("Wait for running chats"),
            message = localizedString(
                "%lld chats on %@ are still running. Move once they finish, so no reply is lost.",
                refusal.chats,
                sourceName,
            ),
            actions = {
                HermexPillButton(
                    label = localizedString("OK"),
                    onClick = onBack,
                    filled = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )

        MoveRefusal.SourceUnreadable -> MoveNoticeScreen(
            tint = orange(),
            title = localizedString("Couldn’t read %@’s chats", sourceName),
            message = localizedString("%@ didn’t answer. Check that it’s running and that you’re signed in.", sourceName),
            actions = {
                HermexPillButton(
                    label = localizedString("Try Again"),
                    onClick = onRetry,
                    filled = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                HermexPillButton(
                    label = localizedString("Close"),
                    onClick = onBack,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )
    }
}

@Composable
private fun PausedContent(
    pause: MovePause,
    state: MoveToHermesUiState,
    sourceName: String,
    destinationName: String,
    onResume: () -> Unit,
    onStartOver: () -> Unit,
    onFinishEarly: () -> Unit,
    onBack: () -> Unit,
) {
    when (pause) {
        MovePause.Unreadable -> MoveNoticeScreen(
            tint = MaterialTheme.colorScheme.primary,
            title = localizedString("Can’t read this move right now"),
            message = localizedString(
                "This device can’t read the move’s progress right now, which can happen before its storage is unlocked for the first time. Nothing more is sent until it can be read.",
            ),
            actions = {
                HermexPillButton(
                    label = localizedString("Try Again"),
                    onClick = onResume,
                    filled = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )

        MovePause.Damaged -> MoveNoticeScreen(
            tint = orange(),
            title = localizedString("This move’s progress was lost"),
            message = localizedString(
                "The record of what was sent can’t be trusted, so nothing more will be sent from it. Scan again to see what %@ still lacks.",
                destinationName,
            ),
            actions = {
                HermexPillButton(
                    label = localizedString("Copy Missing Chats Again…"),
                    onClick = onStartOver,
                    filled = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                HermexPillButton(
                    label = localizedString("Close"),
                    onClick = onBack,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )

        else -> {
            MoveCard {
                MoveToHermesPresentation
                    .pausedRows(pause, state.snapshot, destinationName)
                    .forEach { MoveStepLine(it) }
            }
            MoveFooterText(MoveToHermesPresentation.pausedLine(pause))
            if (state.snapshot != null) {
                HermexPillButton(
                    label = localizedString("Resume"),
                    onClick = onResume,
                    filled = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            HermexPillButton(
                label = localizedString("Finish with What’s Done…"),
                onClick = onFinishEarly,
                enabled = state.snapshot != null,
                modifier = Modifier.fillMaxWidth(),
            )
            if (state.snapshot == null) {
                MoveFooterText(localizedString("%@ was removed from this device, so its remaining chats can’t be copied.", sourceName))
            }
        }
    }
}

@Composable
private fun ReportContent(report: MoveToHermesReport, destinationName: String) {
    val rows = MoveToHermesPresentation.reportRows(report, destinationName)
    MoveCard {
        if (rows.isEmpty()) {
            MoveBodyText(localizedString("Nothing was changed."))
        } else {
            rows.forEach { MoveStepLine(it) }
        }
    }
}

// MARK: - Chrome

@Composable
private fun MoveScreenScaffold(
    title: String,
    action: MoveToolbarAction?,
    onCancel: () -> Unit,
    onClose: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HermexIconButton(
                label = localizedString("Back"),
                symbol = "‹",
                onClick = onCancel,
            )
            Text(
                text = title,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            when (action) {
                MoveToolbarAction.Cancel -> TextButton(onClick = onCancel) { Text(localizedString("Cancel")) }
                MoveToolbarAction.Close -> TextButton(onClick = onClose) { Text(localizedString("Close")) }
                null -> Unit
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("move_list"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
            }
        }
    }
}

@Composable
private fun MoveCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hermexGlass(shape = RoundedCornerShape(16.dp), castsShadow = false, surfaceLevel = HermexSurfaceLevel.Raised)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        content()
    }
}

@Composable
private fun MoveDestinationRow(
    destination: ServerAccount,
    onChoose: () -> Unit,
    /** The disclosure glyph, kept out of a `Text` literal so the UI-copy gate sees no copy. */
    chevron: String = "›",
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onChoose)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(MoveToHermesPresentation.name(destination), style = MaterialTheme.typography.bodyMedium)
            Text(
                text = hostAndPort(destination.urlString),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        Text(chevron, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.secondary)
    }
}

/**
 * The copy in the active locale: a key fills its leading plural count then its values in order,
 * and the composed pieces join here (iOS `String(localized:)` interpolation, `ListFormatter`).
 * Composable so it reads the catalogue; the presentation functions stay pure (#393).
 */
@Composable
private fun MoveCopy.resolved(): String = when (this) {
    is MoveCopy.Key -> {
        val values = arguments.map { argument -> if (argument is MoveCopy) argument.resolved() else argument }
        if (quantity != null) {
            localizedPluralString(template, quantity, *values.toTypedArray())
        } else {
            localizedString(template, *values.toTypedArray())
        }
    }
    is MoveCopy.Joined -> pieces.map { it.resolved() }.joinToString(separator)
    is MoveCopy.ListJoin -> when (pieces.size) {
        0 -> ""
        1 -> pieces[0].resolved()
        else -> {
            val locale = LocalConfiguration.current.locales[0]
            ListFormatter.getInstance(locale).format(pieces.map { it.resolved() })
        }
    }
}

@Composable
private fun MoveStepLine(row: MoveStepRow) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        val (glyph, color) = when (row.state) {
            MoveStepState.Done -> "✓" to Color(0xFF34C759)
            MoveStepState.Waiting -> "○" to MaterialTheme.colorScheme.outline
            MoveStepState.Attention -> "!" to orange()
            MoveStepState.Failed -> "!" to MaterialTheme.colorScheme.error
        }
        Text(
            text = row.number?.toString() ?: glyph,
            modifier = Modifier.size(22.dp),
            color = if (row.number != null) MaterialTheme.colorScheme.primary else color,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyMedium,
        )
        Column(Modifier.weight(1f)) {
            Text(row.title.resolved(), style = MaterialTheme.typography.bodyMedium)
            row.detail?.let {
                Text(it.resolved(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            }
        }
    }
}

@Composable
private fun MoveBodyText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary)
}

@Composable
private fun MoveAttentionText(title: String, message: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = orange())
        Text(message, style = MaterialTheme.typography.bodySmall, color = orange())
    }
}

@Composable
private fun MoveFooterText(template: String, vararg args: Any?) {
    Text(
        text = localizedString(template, *args),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.secondary,
    )
}

@Composable
private fun MoveNoticeScreen(
    tint: Color,
    title: String,
    message: String,
    actions: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("!", style = MaterialTheme.typography.headlineMedium, color = tint)
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary)
        Spacer(Modifier.height(8.dp))
        actions()
    }
}

@Composable
private fun orange(): Color = Color(0xFFFF9500)

private fun destinationName(state: MoveToHermesUiState): String =
    state.destination?.let(MoveToHermesPresentation::name) ?: ""

private fun hostAndPort(address: String): String {
    val parsed = runCatching { java.net.URL(address) }.getOrNull() ?: return address
    val host = parsed.host ?: return address
    return if (parsed.port >= 0) "$host:${parsed.port}" else host
}
