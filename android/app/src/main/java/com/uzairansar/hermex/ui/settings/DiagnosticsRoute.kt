package com.uzairansar.hermex.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.data.diagnostics.DiagnosticRow
import com.uzairansar.hermex.data.diagnostics.DiagnosticsRows
import com.uzairansar.hermex.data.diagnostics.DiagnosticsStore
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.localization.localizedStringFormat
import com.uzairansar.hermex.ui.theme.HermexIconButton
import com.uzairansar.hermex.ui.theme.HermexSurfaceLevel
import com.uzairansar.hermex.ui.theme.hermexGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * About -> Diagnostics, ported from iOS `SettingsDiagnosticsPage` (#1397): the kept reports,
 * newest first, each opening its exact copied JSON; delete one, Delete All with confirmation,
 * and the empty state when none are kept.
 */
@Composable
fun DiagnosticsRoute(
    store: DiagnosticsStore,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<DiagnosticsStore.Entry>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmingDeleteAll by rememberSaveable { mutableStateOf(false) }

    suspend fun reload() {
        entries = withContext(Dispatchers.IO) { store.entries() }
        loaded = true
    }

    LaunchedEffect(store) { reload() }

    val rows = remember(entries) { DiagnosticsRows.from(entries) }
    val selected = rows.firstOrNull { it.id == selectedId && it.text != null }

    if (selected != null) {
        DiagnosticReportDetail(
            row = selected,
            context = context,
            onBack = { selectedId = null },
            onDelete = {
                scope.launch {
                    withContext(Dispatchers.IO) { store.delete(selected.id) }
                    selectedId = null
                    reload()
                }
            },
        )
        return
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HermexIconButton(
                    label = localizedString("Back"),
                    symbol = "<",
                    onClick = onBack,
                )
                Text(
                    localizedString("Diagnostics"),
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                if (rows.isNotEmpty()) {
                    TextButton(onClick = { confirmingDeleteAll = true }) {
                        Text(
                            localizedString("Delete All"),
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            if (rows.isEmpty()) {
                if (loaded) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                localizedString("No Reports"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                localizedString("No reports yet. Android decides when to deliver crash and hang reports, so a recent problem may not show here yet."),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 12.dp,
                        bottom = 36.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .hermexGlass(
                                    shape = RoundedCornerShape(18.dp),
                                    castsShadow = false,
                                    surfaceLevel = HermexSurfaceLevel.Raised,
                                )
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                        ) {
                            rows.forEachIndexed { index, row ->
                                DiagnosticReportRow(
                                    row = row,
                                    onClick = { if (row.text != null) selectedId = row.id },
                                )
                                if (index != rows.lastIndex) {
                                    androidx.compose.material3.HorizontalDivider(
                                        modifier = Modifier.padding(vertical = 2.dp),
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f),
                                    )
                                }
                            }
                        }
                    }
                    item {
                        Text(
                            localizedString("Android delivers these reports. Hermex keeps up to 10 for 14 days, on this device only."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
            }
        }
        if (confirmingDeleteAll) {
            AlertDialog(
                onDismissRequest = { confirmingDeleteAll = false },
                title = { Text(localizedString("Delete all diagnostic reports?")) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmingDeleteAll = false
                            scope.launch {
                                withContext(Dispatchers.IO) { store.deleteAll() }
                                reload()
                            }
                        },
                    ) {
                        Text(localizedString("Delete All"), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmingDeleteAll = false }) {
                        Text(localizedString("Cancel"))
                    }
                },
            )
        }
    }
}

@Composable
private fun DiagnosticReportRow(
    row: DiagnosticRow,
    onClick: () -> Unit,
) {
    val detail = rowDetail(row)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = row.text != null, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            localizedString(row.titleKey),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
}

@Composable
private fun DiagnosticReportDetail(
    row: DiagnosticRow,
    context: Context,
    onBack: () -> Unit,
    onDelete: () -> Unit,
) {
    val text = row.text.orEmpty()
    var isCopied by remember(text) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HermexIconButton(
                label = localizedString("Back"),
                symbol = "<",
                onClick = onBack,
            )
            Text(
                localizedString(row.titleKey),
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(
                onClick = {
                    copyToClipboard(context, "Hermex diagnostic report", text)
                    isCopied = true
                },
            ) {
                Text(if (isCopied) localizedString("Copied") else localizedString("Copy"))
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onDelete) {
                Text(
                    localizedString("Delete"),
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        SelectionContainer(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun rowDetail(row: DiagnosticRow): String {
    val start = row.windowStartMillis
    val end = row.windowEndMillis
    if (row.kind != null && start != null && end != null) {
        val formatter = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
        val window = DiagnosticsRows.windowDescription(start, end) { millis ->
            formatter.format(Date(millis))
        }
        val build = row.appBuildVersion?.takeIf { it.isNotBlank() }
        return if (build != null) {
            localizedStringFormat("%@ · Build %@", window, build)
        } else {
            window
        }
    }
    val formatter = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    return formatter.format(Date(row.receivedAtMillis))
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
}
