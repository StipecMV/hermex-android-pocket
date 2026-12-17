package com.uzairansar.hermex.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.R
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.localization.localizedStringFormat
import com.uzairansar.hermex.ui.theme.HermexIconButton
import com.uzairansar.hermex.ui.theme.HermexSurfaceLevel
import com.uzairansar.hermex.ui.theme.HermexPillButton
import com.uzairansar.hermex.ui.theme.hermexGlass

/**
 * A Hermes chat's toolbar entry to its delegated workers (iOS `HermesDelegatedWorkButton`,
 * `HermesDelegatedWorkView.swift:4-27`): its own glass button beside the action cluster,
 * `person.2` and a plain count, shown while any worker is active.
 */
@Composable
internal fun HermesDelegatedWorkButton(
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = localizedStringFormat("Delegated work, %lld active workers", count)
    Row(
        modifier = modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .hermexGlass(shape = RoundedCornerShape(22.dp), castsShadow = false)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .semantics { contentDescription = label }
            .testTag("hermes_delegated_work_button"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Image(
            painter = painterResource(R.drawable.ic_hermex_people),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurface),
        )
        Text(
            text = count.coerceAtMost(99).toString(),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/**
 * A bounded preview at the live end of the transcript (iOS `HermesDelegatedWorkInlineView`,
 * `HermesDelegatedWorkView.swift:29-117`): Active workers, the first three rows, and View all.
 */
@Composable
internal fun HermesDelegatedWorkInline(
    work: HermesDelegatedWorkState,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (work.activeCount <= 0) return
    val shape = RoundedCornerShape(15.dp)
    val viewAll = localizedString("View all")
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .hermexGlass(
                shape = shape,
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Raised,
            )
            .clickable(onClickLabel = viewAll, onClick = onOpen)
            .padding(12.dp)
            .testTag("hermes_delegated_work_inline"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Image(
                painter = painterResource(R.drawable.ic_hermex_people),
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurface),
            )
            Text(
                text = localizedString("Active workers"),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = work.activeCount.toString(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        work.workers.take(INLINE_PREVIEW_COUNT).forEach { worker ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = (worker.depth.coerceAtMost(2) * 12).dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = workerGoalLabel(worker),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = workerStatusLabel(worker).uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    WorkerToolLabel(worker = worker, modifier = Modifier.weight(1f))
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = viewAll,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            Image(
                painter = painterResource(R.drawable.ic_hermex_chevron_right),
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

/**
 * The delegated-work list sheet (iOS `HermesDelegatedWorkView`,
 * `HermesDelegatedWorkView.swift:119-298`): every live worker, its opt-in tail, interrupt
 * controls, refresh and the bounded footer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HermesDelegatedWorkSheet(
    work: HermesDelegatedWorkState,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onShowTail: (HermesDelegatedWorker) -> Unit,
    onHideTail: () -> Unit,
    onInterrupt: (HermesDelegatedWorker) -> Unit,
    onPrepareSteer: (HermesDelegatedWorker) -> HermesDelegatedWork.SteerAction? = { null },
    onSteer: suspend (HermesDelegatedWork.SteerAction, String) -> Boolean = { _, _ -> false },
) {
    var pendingInterrupt by remember { mutableStateOf<HermesDelegatedWorker?>(null) }
    var pendingSteer by remember { mutableStateOf<HermesDelegatedWork.SteerAction?>(null) }
    var steerText by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(work.attachSerial) {
        pendingSteer = null
        pendingInterrupt = null
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.85f)
                .navigationBarsPadding()
                .padding(start = 18.dp, top = 8.dp, end = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = localizedString("Delegated work"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                HermexIconButton(
                    label = localizedString("Refresh delegated work"),
                    symbol = "\u21bb",
                    onClick = onRefresh,
                    enabled = !work.isRefreshing,
                    tonalContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    modifier = Modifier.size(44.dp),
                )
                TextButton(onClick = onDismiss) {
                    Text(localizedString("Done"))
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .testTag("hermes_delegated_work_sheet"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                work.errorMessage?.let { error ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_hermex_exclamation_triangle),
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                        )
                        Text(
                            text = localizedString(error),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (work.workers.isEmpty()) {
                    DelegatedWorkEmptyState(isRefreshing = work.isRefreshing)
                } else {
                    Text(
                        text = localizedString("Active workers"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    work.workers.forEach { worker ->
                        DelegatedWorkerRow(
                            worker = worker,
                            work = work,
                            onShowTail = onShowTail,
                            onHideTail = onHideTail,
                            onInterrupt = { pendingInterrupt = worker },
                            onSteer = { pendingSteer = onPrepareSteer(worker) },
                        )
                    }
                    Text(
                        text = if (work.omittedWorkerCount > 0) {
                            localizedStringFormat(
                                "Showing the first %lld workers. %lld more are active.",
                                HermesDelegatedWork.MAXIMUM_WORKERS,
                                work.omittedWorkerCount,
                            )
                        } else {
                            localizedString("Tails load only when requested and are limited to 16 KB.")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    pendingSteer?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingSteer = null },
            title = { Text(localizedString("Steer worker")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = steerText,
                        onValueChange = { steerText = it },
                        singleLine = false,
                        label = { Text(localizedString("Message")) },
                        modifier = Modifier.fillMaxWidth().testTag("hermes_delegated_steer_field"),
                    )
                    Text(
                        localizedString(
                            "The worker reads this after its current tool. If it is already finishing, it may not see it.",
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingSteer = null
                        steerText = ""
                    },
                ) { Text(localizedString("Cancel")) }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val text = steerText
                        pendingSteer = null
                        scope.launch {
                            if (onSteer(action, text)) steerText = ""
                        }
                    },
                    enabled = steerText.trim().isNotEmpty(),
                    modifier = Modifier.testTag("hermes_delegated_steer_send"),
                ) { Text(localizedString("Send")) }
            },
        )
    }
    pendingInterrupt?.let { worker ->
        val title = if (work.workers.any { it.identity == worker.identity }) {
            localizedStringFormat("Interrupt \u201c%@\u201d?", workerGoalLabel(worker))
        } else {
            localizedString("Interrupt this worker?")
        }
        AlertDialog(
            onDismissRequest = { pendingInterrupt = null },
            title = { Text(title) },
            text = {
                Text(
                    localizedString(
                        "This stops this delegated worker now. Hermex cannot resume it. The parent and sibling workers keep running.",
                    ),
                )
            },
            dismissButton = {
                TextButton(onClick = { pendingInterrupt = null }) {
                    Text(localizedString("Cancel"))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingInterrupt = null
                        onInterrupt(worker)
                    },
                ) {
                    Text(
                        text = localizedString("Interrupt worker"),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
        )
    }
}

@Composable
private fun DelegatedWorkEmptyState(isRefreshing: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 36.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Image(
            painter = painterResource(R.drawable.ic_hermex_people),
            contentDescription = null,
            modifier = Modifier.size(28.dp),
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
        )
        Text(
            text = localizedString("No active workers"),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = if (isRefreshing) {
                localizedString("Refreshing delegated work\u2026")
            } else {
                localizedString("Workers appear here while the agent has delegated work in progress.")
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DelegatedWorkerRow(
    worker: HermesDelegatedWorker,
    work: HermesDelegatedWorkState,
    onShowTail: (HermesDelegatedWorker) -> Unit,
    onHideTail: () -> Unit,
    onInterrupt: () -> Unit,
    onSteer: () -> Unit,
) {
    val identity = worker.identity
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (worker.depth.coerceAtMost(4) * 16).dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = workerGoalLabel(worker),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = workerStatusLabel(worker).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            worker.model?.let { model ->
                WorkerMetaLabel(iconRes = R.drawable.ic_lucide_cpu, text = model)
            }
            if (worker.lastTool != null || worker.toolCount != null) {
                WorkerToolLabel(worker = worker)
            }
        }
        if (work.loadingTail == identity) {
            Text(
                text = localizedString("Loading tail\u2026"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (work.tail?.worker == identity) {
            DelegatedWorkerTailView(tail = work.tail)
        }
        if (work.steeredWorker == identity) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_hermex_arrow_up),
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                )
                Text(
                    text = localizedString("Steer sent"),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val showingTail = work.tail?.worker == identity
            HermexPillButton(
                label = if (showingTail) localizedString("Hide tail") else localizedString("Show tail"),
                onClick = {
                    if (showingTail) onHideTail() else onShowTail(worker)
                },
                enabled = work.loadingTail == null && work.interruptingWorker == null,
            )
            Spacer(Modifier.weight(1f))
            HermexPillButton(
                label = localizedString("Steer…"),
                onClick = onSteer,
                enabled = worker.canInterrupt && work.steeringWorker == null &&
                    work.interruptingWorker == null && work.interruptedWorker != identity,
                modifier = Modifier.testTag("hermes_delegated_steer"),
            )
            if (work.interruptedWorker == identity) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_hermex_stop_fill),
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                    )
                    Text(
                        text = localizedString("Interrupt sent"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                HermexPillButton(
                    label = localizedString("Interrupt"),
                    onClick = onInterrupt,
                    enabled = worker.canInterrupt && work.interruptingWorker == null,
                    outlinedContentColor = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun DelegatedWorkerTailView(tail: HermesDelegatedTail) {
    if (tail.available) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 180.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                    .verticalScroll(rememberScrollState())
                    .padding(10.dp),
            ) {
                Text(
                    text = tail.text.ifEmpty { localizedString("No output yet.") },
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                )
            }
            if (tail.truncated) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_lucide_scissors),
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                    )
                    Text(
                        text = localizedString("Showing the latest 16 KB"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    } else {
        Text(
            text = localizedString("Live output is no longer available for this worker."),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WorkerToolLabel(
    worker: HermesDelegatedWorker,
    modifier: Modifier = Modifier,
) {
    val tool = worker.lastTool
    val count = worker.toolCount
    when {
        tool != null -> WorkerMetaLabel(
            iconRes = R.drawable.ic_lucide_hammer,
            text = tool,
            modifier = modifier,
        )
        count != null -> WorkerMetaLabel(
            iconRes = R.drawable.ic_lucide_hammer,
            text = localizedString("%lld tools", count),
            modifier = modifier,
        )
    }
}

@Composable
private fun WorkerMetaLabel(
    iconRes: Int,
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = null,
            modifier = Modifier.size(12.dp),
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
    }
}

@Composable
private fun workerGoalLabel(worker: HermesDelegatedWorker): String =
    if (worker.goal == HermesDelegatedWorker.DEFAULT_GOAL) {
        localizedString("Delegated worker")
    } else {
        worker.goal
    }

@Composable
private fun workerStatusLabel(worker: HermesDelegatedWorker): String =
    if (worker.status == HermesDelegatedWorker.DEFAULT_STATUS) {
        localizedString("Working")
    } else {
        worker.status
    }

private const val INLINE_PREVIEW_COUNT = 3
