package com.uzairansar.hermex.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uzairansar.hermex.data.settings.ConnectedAppsModel
import com.uzairansar.hermex.data.settings.ConnectedAppsState
import com.uzairansar.hermex.data.settings.HermesConnectedApp
import com.uzairansar.hermex.ui.localization.localizedString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The Connected Apps page (#1629), opened from a Hermes server's Settings page (iOS
 * `ConnectedAppsView`, `ConnectedAppsView.swift:8-341`): the apps one Profile's Nous account can
 * connect, the connected ones on top and the rest by category. An app signs in on Nous Portal in
 * a browser, and one that has an account opens to its accounts, each with its own Disconnect.
 */
@Composable
fun ConnectedAppsRoute(
    model: ConnectedAppsModel,
    onBack: () -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var showProfilePicker by rememberSaveable { mutableStateOf(false) }
    var appDetailId by rememberSaveable { mutableStateOf<String?>(null) }
    var removingAccountId by remember { mutableStateOf<String?>(null) }

    // A sign-in opens the portal in the browser and tells the host once the phone comes back.
    var browserGate by remember { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    var sawBackground by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> if (browserGate != null) sawBackground = true
                Lifecycle.Event.ON_RESUME -> {
                    if (sawBackground) {
                        sawBackground = false
                        browserGate?.complete(Unit)
                        browserGate = null
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val browse: suspend (String) -> Unit = { url ->
        val gate = CompletableDeferred<Unit>()
        sawBackground = false
        browserGate = gate
        val opened = runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.isSuccess
        if (!opened) {
            browserGate = null
            gate.complete(Unit)
        }
        withTimeoutOrNull(BROWSER_RETURN_TIMEOUT_MILLIS) { gate.await() }
        Unit
    }

    LaunchedEffect(model) { model.load() }

    val detailApp = appDetailId?.let { state.app(it) }
    LaunchedEffect(detailApp, detailApp?.accounts?.size) {
        if (appDetailId != null && (detailApp == null || detailApp.accounts.isEmpty())) {
            appDetailId = null
        }
    }

    if (appDetailId != null && detailApp != null && state.profile != null) {
        val profile = state.profile.orEmpty()
        HostPage(
            title = detailApp.name,
            onBack = { appDetailId = null },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Spacer(Modifier.height(4.dp))
                HostCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ConnectedAppLogo(app = detailApp, side = 48)
                        detailApp.summary?.let { summary ->
                            Text(
                                summary,
                                modifier = Modifier.padding(start = 12.dp).weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
                HostSectionTitle("Accounts")
                HostCard {
                    detailApp.accounts.forEachIndexed { index, account ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    account.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    localizedString(
                                        when {
                                            account.isConnected -> "Connected"
                                            account.isPending -> "Waiting for sign-in"
                                            else -> "Needs reconnecting"
                                        },
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                            }
                            TextButton(
                                onClick = { removingAccountId = account.id },
                                enabled = state.busyApp == null,
                            ) {
                                Text(localizedString("Disconnect"), color = MaterialTheme.colorScheme.error)
                            }
                        }
                        if (index != detailApp.accounts.lastIndex) HostDivider()
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
        removingAccountId?.let { accountId ->
            val account = detailApp.accounts.firstOrNull { it.id == accountId }
            if (account != null) {
                AlertDialog(
                    onDismissRequest = { removingAccountId = null },
                    title = { Text(localizedString("Disconnect %@?", detailApp.name)) },
                    text = {
                        Text(
                            localizedString(
                                "Hermes on this server will lose access to this %@ account for the %@ Profile.",
                                detailApp.name,
                                profile,
                            ),
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                removingAccountId = null
                                scope.launch { model.disconnect(account, detailApp) }
                            },
                        ) {
                            Text(localizedString("Disconnect"), color = MaterialTheme.colorScheme.error)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { removingAccountId = null }) {
                            Text(localizedString("Cancel"))
                        }
                    },
                )
            }
        }
        return
    }

    HostPage(title = "Connected Apps", onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            val profile = state.profile
            if (profile != null) {
                HostCard {
                    if (state.profiles.size > 1) {
                        HostClickableRow(
                            enabled = state.busyApp == null,
                            onClick = { showProfilePicker = true },
                        ) {
                            Text(
                                localizedString("Profile"),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                profile,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    } else {
                        HostLabeledRow(label = "Profile", value = profile)
                    }
                }
                HostFootnote("Connected apps run through Nous Portal. Connecting your first app creates a free Nous identity on this server if it has none.")
            }
            HostSearchField(
                value = state.query,
                onValueChange = model::query,
                placeholder = "Search apps",
            )

            when (val status = state.status) {
                ConnectedAppsState.Status.Loading -> HostEmptyState(title = "Loading apps…")
                is ConnectedAppsState.Status.Failed -> HostEmptyState(
                    title = "Couldn't Load Connected Apps",
                    message = status.message,
                    actionLabel = "Try Again",
                    onAction = { scope.launch { model.load() } },
                )
                is ConnectedAppsState.Status.DeadEnd -> HostEmptyState(
                    title = status.deadEnd.titleKey,
                    message = localizedString(status.deadEnd.explanationKey),
                    actionLabel = "Refresh",
                    onAction = { scope.launch { model.load() } },
                )
                is ConnectedAppsState.Status.Loaded -> {
                    val connected = state.connected
                    val available = state.available
                    if (connected.isNotEmpty()) {
                        HostSectionTitle("Connected")
                        HostCard {
                            connected.forEachIndexed { index, app ->
                                ConnectedAppRow(
                                    app = app,
                                    model = model,
                                    state = state,
                                    scope = scope,
                                    browse = browse,
                                    onOpen = { appDetailId = app.id },
                                )
                                if (index != connected.lastIndex) HostDivider()
                            }
                        }
                    }
                    if (state.categories.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            HostChip(
                                title = localizedString("All"),
                                selected = state.category == null,
                                onClick = { model.category(null) },
                            )
                            state.categories.forEach { category ->
                                HostChip(
                                    title = category,
                                    selected = state.category == category,
                                    onClick = { model.category(category) },
                                )
                            }
                        }
                    }
                    available.forEach { section ->
                        if (section.id.isNotEmpty()) {
                            Text(
                                section.id,
                                modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 2.dp),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        HostCard {
                            section.apps.forEachIndexed { index, app ->
                                ConnectedAppRow(
                                    app = app,
                                    model = model,
                                    state = state,
                                    scope = scope,
                                    browse = browse,
                                    onOpen = { appDetailId = app.id },
                                )
                                if (index != section.apps.lastIndex) HostDivider()
                            }
                        }
                    }
                    if (connected.isEmpty() && available.isEmpty() && state.query.isNotEmpty()) {
                        HostEmptyState(title = localizedString("No Results"))
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    state.actionError?.let { error ->
        AlertDialog(
            onDismissRequest = { model.clearActionError() },
            title = { Text(localizedString("Couldn't Update Connected Apps")) },
            text = { Text(error.resolved()) },
            confirmButton = {
                TextButton(onClick = { model.clearActionError() }) {
                    Text(localizedString("OK"))
                }
            },
        )
    }

    if (showProfilePicker && state.profile != null) {
        AlertDialog(
            onDismissRequest = { showProfilePicker = false },
            title = { Text(localizedString("Profile")) },
            text = {
                Column {
                    state.profiles.forEach { name ->
                        HostClickableRow(
                            onClick = {
                                showProfilePicker = false
                                scope.launch { model.select(name) }
                            },
                        ) {
                            Text(
                                name,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (name == state.profile) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showProfilePicker = false }) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }
}

private const val BROWSER_RETURN_TIMEOUT_MILLIS = 10 * 60 * 1000L

@Composable
private fun ConnectedAppLogo(app: HermesConnectedApp, side: Int) {
    Box(
        modifier = Modifier
            .size(side.dp)
            .clip(RoundedCornerShape((side * 0.24f).dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            app.name.take(1).uppercase(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
}

@Composable
private fun ConnectedAppRow(
    app: HermesConnectedApp,
    model: ConnectedAppsModel,
    state: ConnectedAppsState,
    scope: kotlinx.coroutines.CoroutineScope,
    browse: suspend (String) -> Unit,
    onOpen: () -> Unit,
) {
    val isBusy = state.busyApp == app.id
    val isLocked = state.busyApp != null
    val opensDetail = app.accounts.any { !it.isPending }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (app.state == HermesConnectedApp.State.TurnedOff) 0.5f else 1f)
            .then(if (opensDetail) Modifier.clickable(onClick = onOpen) else Modifier)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ConnectedAppLogo(app = app, side = 40)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                app.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val note: String? = when (app.state) {
                HermesConnectedApp.State.Waiting -> localizedString("Waiting for sign-in")
                HermesConnectedApp.State.NeedsReconnect -> localizedString("Needs reconnecting")
                HermesConnectedApp.State.TurnedOff -> localizedString("Turned off in Nous Portal")
                HermesConnectedApp.State.NotConnected, HermesConnectedApp.State.Connected -> app.summary
            }
            if (note != null) {
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (isBusy) {
            Text(
                localizedString("Working…"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        } else {
            when (app.state) {
                HermesConnectedApp.State.NotConnected -> TextButton(
                    onClick = { scope.launch { model.connect(app, browse) } },
                    enabled = !isLocked,
                ) {
                    Text(localizedString("Connect"))
                }
                HermesConnectedApp.State.NeedsReconnect -> TextButton(
                    onClick = { scope.launch { model.connect(app, browse) } },
                    enabled = !isLocked,
                ) {
                    Text(localizedString("Reconnect"))
                }
                HermesConnectedApp.State.Waiting -> Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = { scope.launch { model.connect(app, browse) } },
                        enabled = !isLocked,
                    ) {
                        Text(localizedString("Continue"))
                    }
                    TextButton(
                        onClick = { scope.launch { model.cancel(app) } },
                        enabled = !isLocked,
                    ) {
                        Text(localizedString("Cancel"))
                    }
                }
                HermesConnectedApp.State.Connected -> Text(
                    localizedString("Connected"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                HermesConnectedApp.State.TurnedOff -> Unit
            }
        }
    }
}
