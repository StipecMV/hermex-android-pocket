package com.uzairansar.hermex.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.data.security.AppLockState
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.settings.AppIconChoice
import com.uzairansar.hermex.ui.settings.AppIconManager

/**
 * The lock cover (iOS `AppLockView`, `Auth/AppLockWindow.swift`): the app icon alone while the
 * app isn't active or our own prompt is up, so the app switcher never shows the Unlock button;
 * otherwise the lock or the "can't lock" note. Static: nothing animates or repaints.
 */
@Composable
internal fun AppLockScreen(
    state: AppLockState,
    onUnlock: () -> Unit,
    onContinue: () -> Unit,
) {
    val context = LocalContext.current
    val iconChoice = remember(context) {
        runCatching { AppIconManager(context).currentChoice() }.getOrDefault(AppIconChoice.Default)
    }
    // While locked the app underneath must not react to the system back gesture.
    BackHandler(enabled = true) {}
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
    ) {
        val topPadding = maxHeight * 0.3f
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp)
                .padding(top = topPadding, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(iconChoice.previewDrawableRes),
                contentDescription = null,
                modifier = Modifier
                    .size(76.dp)
                    .clip(RoundedCornerShape(17.dp)),
            )
            // Covered, it's the icon alone.
            if (!state.isCovered) {
                when {
                    state.isPasscodeMissing -> PasscodeMissingNote(onContinue = onContinue)
                    state.isLocked -> LockedNote(
                        isAuthenticating = state.isAuthenticating,
                        onUnlock = onUnlock,
                    )
                }
            }
        }
    }
}

@Composable
private fun LockedNote(
    isAuthenticating: Boolean,
    onUnlock: () -> Unit,
) {
    Spacer(Modifier.height(20.dp))
    Text(
        text = localizedString("Hermex is locked"),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { heading() },
    )
    Spacer(Modifier.height(22.dp))
    Button(
        onClick = onUnlock,
        enabled = !isAuthenticating,
        shape = RoundedCornerShape(14.dp),
    ) {
        Text(
            text = localizedString("Unlock"),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun PasscodeMissingNote(onContinue: () -> Unit) {
    Spacer(Modifier.height(20.dp))
    Text(
        text = localizedString("Hermex can’t lock"),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { heading() },
    )
    Spacer(Modifier.height(8.dp))
    Text(
        text = localizedString(
            "This device no longer has a screen lock, so the lock is off. Set a screen lock, then turn the lock back on in Settings.",
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.secondary,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(22.dp))
    Button(
        onClick = onContinue,
        shape = RoundedCornerShape(14.dp),
    ) {
        Text(
            text = localizedString("Continue"),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
    }
}
