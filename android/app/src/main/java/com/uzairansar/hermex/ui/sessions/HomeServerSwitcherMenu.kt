package com.uzairansar.hermex.ui.sessions

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.R
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.localization.localizedStringFormat

/**
 * Long-press menu on the home avatar (iOS `AvatarServerSwitcherMenu`, #283): switches the
 * active server (the active one marked with a checkmark and disabled), plus shortcuts into
 * the Add Server flow and the Settings server list. Holds no switching logic — it calls back
 * into `AuthRepository.activate` and the existing navigation.
 */
@Composable
internal fun HomeServerSwitcherMenu(
    model: HomeServerSwitcherModel,
    onSwitchServer: (String) -> Unit,
    onAddServer: () -> Unit,
    onManageServers: () -> Unit,
) {
    Text(
        localizedString("Servers"),
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.secondary,
    )
    model.entries.forEach { entry ->
        val accessibilityLabel = if (entry.isActive) {
            localizedStringFormat("%@, active server", entry.displayName)
        } else {
            localizedStringFormat("Switch to %@", entry.displayName)
        }
        DropdownMenuItem(
            text = { Text(entry.displayName) },
            onClick = { onSwitchServer(entry.id) },
            enabled = !entry.isActive,
            leadingIcon = if (entry.isActive) {
                {
                    Image(
                        painter = painterResource(R.drawable.ic_hermex_check),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurface),
                    )
                }
            } else {
                null
            },
            modifier = Modifier.semantics { contentDescription = accessibilityLabel },
        )
    }
    HorizontalDivider()
    DropdownMenuItem(
        text = { Text(localizedString("Add Server…")) },
        onClick = onAddServer,
        leadingIcon = {
            Image(
                painter = painterResource(R.drawable.ic_hermex_plus),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurface),
            )
        },
    )
    DropdownMenuItem(
        text = { Text(localizedString("Manage Servers")) },
        onClick = onManageServers,
    )
}
