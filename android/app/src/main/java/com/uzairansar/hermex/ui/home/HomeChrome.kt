package com.uzairansar.hermex.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.R
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.theme.HermexIconButton
import com.uzairansar.hermex.ui.theme.hermexGlass

/**
 * The 2.7 home chrome (iOS `HermesHomeChrome.bottomBarItems`, `HermesHome.swift:50-62`): three
 * floating controls over the bottom of the list — the filter menu on the left, the Bots |
 * Sessions segmented switch in the centre (while Bot Mode is on), and the compose button on the
 * right (Sessions: New Session; Bots: its New Chat menu). The same bar draws on both home tabs,
 * which is why the old top switch, the inline status filter bar and the white "Chat" pill are
 * gone (#658).
 */
@Composable
internal fun HomeBottomBar(
    showsBots: Boolean,
    showSwitch: Boolean,
    onShowsBotsChange: (Boolean) -> Unit,
    filterEnabled: Boolean,
    filterMenu: @Composable () -> Unit,
    composeEnabled: Boolean,
    composeLabel: String,
    composeMenu: (@Composable () -> Unit)? = null,
    onCompose: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 10.dp)
            .testTag("home_bottom_bar"),
    ) {
        if (filterEnabled) {
            var filterOpen by remember { mutableStateOf(false) }
            Box(Modifier.align(Alignment.CenterStart)) {
                HermexIconButton(
                    label = localizedString("Filter"),
                    symbol = "filter",
                    onClick = { filterOpen = true },
                    modifier = Modifier.testTag("home_filter_button"),
                )
                DropdownMenu(
                    expanded = filterOpen,
                    onDismissRequest = { filterOpen = false },
                ) {
                    filterMenu()
                }
            }
        }
        if (showSwitch) {
            HomeTabSwitch(
                showsBots = showsBots,
                onShowsBotsChange = onShowsBotsChange,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        if (composeMenu != null) {
            var composeOpen by remember { mutableStateOf(false) }
            Box(Modifier.align(Alignment.CenterEnd)) {
                HermexIconButton(
                    label = composeLabel,
                    symbol = "compose",
                    onClick = { composeOpen = true },
                    enabled = composeEnabled,
                    modifier = Modifier.testTag("home_compose_button"),
                )
                DropdownMenu(
                    expanded = composeOpen,
                    onDismissRequest = { composeOpen = false },
                ) {
                    composeMenu()
                }
            }
        } else if (onCompose != null) {
            HermexIconButton(
                label = composeLabel,
                symbol = "compose",
                onClick = onCompose,
                enabled = composeEnabled,
                modifier = Modifier.align(Alignment.CenterEnd).testTag("home_compose_button"),
            )
        }
    }
}

/** The iOS `HermesHomeSwitch` segmented control (`pickerStyle(.segmented)`, min width 200). */
@Composable
internal fun HomeTabSwitch(
    showsBots: Boolean,
    onShowsBotsChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .width(200.dp)
            .height(40.dp)
            .hermexGlass(shape = CircleShape, castsShadow = false)
            .padding(3.dp)
            .testTag("sessions_bots_switch"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HomeTabSegment(
            label = localizedString("Bots"),
            selected = showsBots,
            onClick = { onShowsBotsChange(true) },
            modifier = Modifier.weight(1f).testTag("home_tab_bots"),
        )
        HomeTabSegment(
            label = localizedString("Sessions"),
            selected = !showsBots,
            onClick = { onShowsBotsChange(false) },
            modifier = Modifier.weight(1f).testTag("home_tab_sessions"),
        )
    }
}

@Composable
private fun RowScope.HomeTabSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(CircleShape)
            .then(
                if (selected) {
                    Modifier.background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick)
            .semantics { this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.secondary,
            maxLines = 1,
        )
    }
}

/** A checked menu row for the filter menus (iOS `Toggle` rows in `HermesStatusFilterSection`). */
@Composable
internal fun HomeMenuCheckItem(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    testTag: String? = null,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label) },
        onClick = onClick,
        enabled = enabled,
        trailingIcon = if (checked) {
            {
                Image(
                    painterResource(R.drawable.ic_hermex_check),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary),
                )
            }
        } else {
            null
        },
        modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier,
    )
}

/** A plain menu row (actions such as "Mark N Chats as Read" or "Reorder Sections…"). */
@Composable
internal fun HomeMenuItem(
    label: String,
    enabled: Boolean = true,
    testTag: String? = null,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label) },
        onClick = onClick,
        enabled = enabled,
        modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier,
    )
}

/** A section caption inside a filter menu. */
@Composable
internal fun HomeMenuSection(title: String) {
    HorizontalDivider(Modifier.padding(vertical = 4.dp))
    Text(
        title,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.secondary,
    )
}
