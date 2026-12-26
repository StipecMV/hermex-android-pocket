package com.uzairansar.hermex.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.R
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.sessions.HomeServerSwitcherMenu
import com.uzairansar.hermex.ui.sessions.HomeServerSwitcherModel
import com.uzairansar.hermex.ui.theme.HermesHeaderLogo
import com.uzairansar.hermex.ui.theme.HermexColors
import com.uzairansar.hermex.ui.theme.HermexIconButton
import com.uzairansar.hermex.ui.theme.hermexColorFromHex
import com.uzairansar.hermex.ui.theme.hermexGlass

/**
 * The shared home header (iOS `SessionsHeader`, `SessionListComponents.swift:404-604`): the
 * HERMEX wordmark on the left and the search capsule on the right, whose trailing button is the
 * account avatar (tap = settings, hold = server switcher; while the search is expanded it turns
 * into the close button). Both home tabs draw it — Sessions and the Bots inbox.
 */
@Composable
internal fun HomeHeader(
    avatarInitials: String,
    avatarColorHex: String,
    servers: HomeServerSwitcherModel,
    query: String,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    onSettings: () -> Unit,
    onSwitchServer: (String) -> Unit,
    onAddServer: () -> Unit,
    onManageServers: () -> Unit,
    searchLabel: String = stringResource(R.string.search_sessions),
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(if (searchExpanded) 0.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!searchExpanded) {
            HermesHeaderLogo(
                modifier = Modifier
                    .width(160.dp)
                    .height(46.dp),
                tint = hermexColorFromHex(avatarColorHex) ?: HermexColors.HeaderGold,
            )
            Spacer(Modifier.weight(1f))
        }
        SessionSearchChrome(
            query = query,
            avatarInitials = avatarInitials,
            avatarColorHex = avatarColorHex,
            servers = servers,
            expanded = searchExpanded,
            onExpandedChange = onSearchExpandedChange,
            onQueryChange = onQueryChange,
            onSearch = onSearch,
            onClear = onClear,
            onSettings = onSettings,
            onSwitchServer = onSwitchServer,
            onAddServer = onAddServer,
            onManageServers = onManageServers,
            searchLabel = searchLabel,
            modifier = if (searchExpanded) Modifier.weight(1f) else Modifier,
        )
    }
}

@Composable
private fun SessionSearchChrome(
    query: String,
    avatarInitials: String,
    avatarColorHex: String,
    servers: HomeServerSwitcherModel,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    onSettings: () -> Unit,
    onSwitchServer: (String) -> Unit,
    onAddServer: () -> Unit,
    onManageServers: () -> Unit,
    searchLabel: String,
    modifier: Modifier = Modifier,
) {
    var switcherExpanded by rememberSaveable { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(expanded) {
        if (expanded) {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }
    Row(
        modifier = modifier
            .height(48.dp)
            .then(if (expanded) Modifier.fillMaxWidth() else Modifier.width(96.dp))
            .hermexGlass(shape = CircleShape, castsShadow = false)
            .padding(horizontal = 2.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(if (expanded) 8.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (expanded) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isBlank()) {
                    Text(
                        searchLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .testTag("session_search_field"),
                )
            }
            if (query.isNotBlank()) {
                HermexIconButton(localizedString("Clear"), "x", onClear, tonalContainerColor = Color.Transparent)
            }
        } else {
            HermexIconButton(
                label = searchLabel,
                symbol = "⌕",
                onClick = { onExpandedChange(true) },
                tonalContainerColor = Color.Transparent,
            )
        }
        Box {
            HermexIconButton(
                label = if (expanded) stringResource(R.string.close_search) else stringResource(R.string.settings_title),
                symbol = if (expanded) "x" else avatarInitials,
                onClick = {
                    if (expanded) {
                        keyboardController?.hide()
                        onClear()
                        onExpandedChange(false)
                    } else {
                        onSettings()
                    }
                },
                filled = !expanded,
                filledContainerColor = hermexColorFromHex(avatarColorHex) ?: HermexColors.HeaderGold,
                filledContentColor = Color.Black,
                tonalContainerColor = Color.Transparent,
                onLongClick = if (expanded) null else ({ switcherExpanded = true }),
                onLongClickLabel = if (expanded) null else localizedString("Switch"),
            )
            if (!expanded) {
                DropdownMenu(
                    expanded = switcherExpanded,
                    onDismissRequest = { switcherExpanded = false },
                ) {
                    HomeServerSwitcherMenu(
                        model = servers,
                        onSwitchServer = { id ->
                            switcherExpanded = false
                            onSwitchServer(id)
                        },
                        onAddServer = {
                            switcherExpanded = false
                            onAddServer()
                        },
                        onManageServers = {
                            switcherExpanded = false
                            onManageServers()
                        },
                    )
                }
            }
        }
    }
}

