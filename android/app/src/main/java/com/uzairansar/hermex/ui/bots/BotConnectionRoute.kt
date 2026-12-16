package com.uzairansar.hermex.ui.bots

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.data.connection.BotAddressError
import com.uzairansar.hermex.data.connection.SavedHermesSignIn
import com.uzairansar.hermex.data.repository.AuthRepository
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.localization.localizedStringFormat
import kotlinx.coroutines.launch
import okhttp3.HttpUrl

/**
 * The "Connect to your dashboard" form (iOS `BotConnectionView`, 861 lines): an address and its
 * sign-in, the stored password kept so typing replaces it and Connect alone retries as is, the
 * saved sign-in state and its errors, and the saved sign-ins other webui servers keep at the
 * same address (#364). Wired from the Bots inbox's "Bot connection" entry.
 */
@Composable
fun BotConnectionRoute(
    server: HttpUrl,
    authRepository: AuthRepository,
    isServerSignIn: Boolean,
    onDone: () -> Unit,
    onSaved: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val setup = remember(server, authRepository, isServerSignIn) {
        BotConnectionSetup(
            server = server,
            authRepository = authRepository,
            isServerSignIn = isServerSignIn,
            onSaved = onSaved,
        )
    }
    LaunchedEffect(setup) { setup.load() }
    val state by setup.state.collectAsState()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var confirmingRemoval by rememberSaveable { mutableStateOf(false) }
    var copiedPrompt by remember { mutableStateOf(false) }
    var showingManualSetup by rememberSaveable { mutableStateOf(false) }

    BackHandler {
        setup.cancel()
        onDone()
    }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp)
                .testTag("bot_connection_form"),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    localizedString("Hermes connection"),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                TextButton(onClick = {
                    setup.cancel()
                    onDone()
                }) {
                    Text(localizedString("Done"))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    localizedString("Connect to your dashboard"),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    localizedString("Use your Hermes dashboard sign-in."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            if (state.isServerSignIn) {
                Text(
                    state.address,
                    modifier = Modifier.testTag("hermes-connection-address"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
            } else {
                OutlinedTextField(
                    value = state.address,
                    onValueChange = setup::updateAddress,
                    modifier = Modifier.fillMaxWidth().testTag("hermes-connection-address"),
                    singleLine = true,
                    enabled = !state.isConnecting,
                    label = { Text(localizedString("Hermes address")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
            }
            state.savedSignIns.takeIf { it.isNotEmpty() && state.reusedSignIn == null }?.let { signIns ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    signIns.forEach { saved ->
                        SavedSignInRow(saved = saved, enabled = !state.isConnecting) {
                            setup.useSavedSignIn(saved)
                        }
                    }
                }
            }
            state.reusedSignIn?.let { reused ->
                Text(
                    localizedStringFormat("Filled in from %@’s Hermes connection.", reused.serverName),
                    modifier = Modifier.testTag("hermes-connection-reused"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            OutlinedTextField(
                value = state.username,
                onValueChange = setup::updateUsername,
                modifier = Modifier.fillMaxWidth().testTag("hermes-connection-username"),
                singleLine = true,
                enabled = !state.isConnecting,
                label = { Text(localizedString("Username")) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
            )
            OutlinedTextField(
                value = state.password,
                onValueChange = setup::updatePassword,
                modifier = Modifier.fillMaxWidth().testTag("hermes-connection-password"),
                singleLine = true,
                enabled = !state.isConnecting,
                label = { Text(localizedString("Password")) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            if (state.headers.isNotEmpty()) {
                OutlinedTextField(
                    value = state.headers.joinToString("\n") { "${it.name}: ${it.value}" },
                    onValueChange = { text ->
                        setup.updateHeaders(
                            text.lineSequence()
                                .map { it.trim() }
                                .filter { it.isNotBlank() }
                                .mapNotNull { line ->
                                    val split = line.indexOf(':').takeIf { it > 0 } ?: return@mapNotNull null
                                    com.uzairansar.hermex.core.network.CustomHeader(
                                        line.substring(0, split).trim(),
                                        line.substring(split + 1).trim(),
                                    )
                                }
                                .toList(),
                        )
                    },
                    modifier = Modifier.fillMaxWidth().testTag("hermes-connection-headers"),
                    enabled = !state.isConnecting,
                    label = { Text(localizedString("Connection Headers")) },
                )
            }
            if (!state.isServerSignIn) {
                state.addressPreview?.let { preview ->
                    Text(
                        localizedStringFormat("Will connect to %@", preview),
                        modifier = Modifier.testTag("hermes-connection-address-preview"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                Text(
                    localizedString("Domains, Tailscale names and IP addresses work. You can include http:// or https://."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            state.errorMessage?.let { error ->
                val shown = when (val addressError = state.addressError) {
                    is BotAddressError.Path -> localizedStringFormat(
                        BotAddressError.pathTemplate,
                        "\u2068${addressError.path}\u2069",
                    )
                    BotAddressError.Invalid -> localizedString(addressError.englishMessage)
                    null -> localizedString(error)
                }
                Text(
                    shown,
                    modifier = Modifier.testTag("hermes-connection-error"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Button(
                onClick = {
                    scope.launch {
                        if (setup.connect()) onDone()
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("hermes-connection-connect"),
                enabled = state.canConnect,
            ) {
                Text(
                    if (state.isConnecting) {
                        localizedString("Connecting…")
                    } else {
                        localizedString("Connect")
                    },
                )
            }
            if (state.offersRemoval) {
                TextButton(
                    onClick = { confirmingRemoval = true },
                    modifier = Modifier.fillMaxWidth().testTag("hermes-connection-remove"),
                    enabled = !state.isConnecting,
                ) {
                    Text(localizedString("Remove Hermes connection…"))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    localizedString("Need your connection details?"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    localizedString("Copy a prompt for your Hermes agent. It will check your setup and help you find the right address and sign-in details."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(BotConnectionSetup.prompt))
                    copiedPrompt = true
                }) {
                    Text(if (copiedPrompt) localizedString("Copied") else localizedString("Copy setup prompt"))
                }
                TextButton(onClick = { showingManualSetup = !showingManualSetup }) {
                    Text(localizedString("Manual setup"))
                }
                if (showingManualSetup) {
                    Text(
                        localizedString("Keep Hermes Desktop running. In Settings → Advanced, enable Keep computer awake. The display may dim."),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        localizedString("In Settings → Plugins, enable Bots for the intended Profile. Applies to selects the Profile configuration being edited."),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        localizedString("Desktop and Hermex must use the same password-protected backend. Remote gateway connects Desktop to a backend; it does not expose Desktop’s private local backend to your phone."),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        localizedString("Open each bot’s Bot Chat in Desktop first. Do not start a second backend using the same Profile storage."),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                localizedString("Connection name · optional"),
                style = MaterialTheme.typography.labelLarge,
            )
            OutlinedTextField(
                value = state.name,
                onValueChange = setup::updateName,
                modifier = Modifier.fillMaxWidth().testTag("hermes-connection-name"),
                singleLine = true,
                enabled = !state.isConnecting,
                label = { Text(localizedString("Name")) },
            )
        }
    }

    if (confirmingRemoval) {
        AlertDialog(
            onDismissRequest = { confirmingRemoval = false },
            title = { Text(localizedString("Remove this connection from Hermex?")) },
            text = {
                Text(
                    localizedString(
                        "Saved sign-in details, this connection’s drafts and its notification keys will be deleted. This device stops receiving this host’s notifications. Bots and their work remain on the host.",
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmingRemoval = false
                    scope.launch {
                        if (setup.remove()) onDone()
                    }
                }) {
                    Text(localizedString("Remove Hermes connection"))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingRemoval = false }) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }
}

@Composable
private fun SavedSignInRow(
    saved: SavedHermesSignIn,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            localizedStringFormat("Use the sign-in saved on %@", saved.serverName),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            localizedString("Fills in the username, password and headers."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
}
