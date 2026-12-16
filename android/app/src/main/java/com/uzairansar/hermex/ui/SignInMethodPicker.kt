package com.uzairansar.hermex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.core.model.SignInMethod
import com.uzairansar.hermex.ui.localization.localizedString

/**
 * The Password | Browser picker for a dashboard that offers both (iOS
 * `HermesSignInMethodPicker`, #1539).
 */
@Composable
fun HermesSignInMethodPicker(
    selection: SignInMethod,
    onSelect: (SignInMethod) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().testTag("hermes-sign-in-method"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            localizedString("Sign in with"),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = selection == SignInMethod.Password,
                onClick = { onSelect(SignInMethod.Password) },
                label = { Text(localizedString("Password")) },
            )
            FilterChip(
                selected = selection == SignInMethod.Browser,
                onClick = { onSelect(SignInMethod.Browser) },
                label = { Text(localizedString("Browser")) },
            )
        }
    }
}
