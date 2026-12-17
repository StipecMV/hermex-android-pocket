package com.uzairansar.hermex.ui.settings

import android.icu.text.ListFormatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.ColorFilter
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uzairansar.hermex.R
import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.data.usage.UsageCardTally
import com.uzairansar.hermex.data.usage.UsageFeature
import com.uzairansar.hermex.data.usage.UsageReport
import com.uzairansar.hermex.data.usage.UsageReports
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.theme.HermexIconButton
import com.uzairansar.hermex.ui.theme.HermexSurfaceLevel
import com.uzairansar.hermex.ui.theme.hermexGlass
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/**
 * Settings › About › Usage Reports (#1662), ported from iOS `SettingsUsageReportsPage`
 * (`Features/Settings/SettingsUsageReportsPage.swift`): the device-wide switch, what it sends,
 * and what turning it off can't undo.
 */
@Composable
fun UsageReportsRoute(
    usageReports: UsageReports,
    onBack: () -> Unit,
) {
    var showPreview by rememberSaveable { mutableStateOf(false) }
    if (showPreview) {
        UsageReportPreviewContent(usageReports = usageReports, onBack = { showPreview = false })
    } else {
        UsageReportsSettingsContent(
            usageReports = usageReports,
            onBack = onBack,
            onSeeWhatsSent = { showPreview = true },
        )
    }
}

/**
 * The About row that opens the page, showing On/Off like iOS `SettingsAboutPage`'s
 * `NavigationLink` to `SettingsUsageReportsPage`.
 */
@Composable
internal fun UsageReportsAboutRow(
    usageReports: UsageReports?,
    onClick: () -> Unit,
) {
    val consent = usageReports?.consent?.collectAsStateWithLifecycle()?.value
    val value = if (consent?.acceptedVersion != null) localizedString("On") else localizedString("Off")
    SettingsActionRow(
        label = localizedString("Usage Reports"),
        value = value,
        onClick = onClick,
    )
}

@Composable
private fun UsageReportsSettingsContent(
    usageReports: UsageReports,
    onBack: () -> Unit,
    onSeeWhatsSent: () -> Unit,
) {
    val consent by usageReports.consent.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            UsagePageHeader(title = localizedString("Usage Reports"), onBack = onBack)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                UsageSection(footer = localizedString(
                    "A weekly summary of which versions and features you use goes to the developer. Never message text, server addresses or file names. One setting for this device and every server.",
                )) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 54.dp)
                            .toggleable(
                                value = consent.acceptedVersion != null,
                                role = Role.Switch,
                                onValueChange = { enabled ->
                                    if (enabled) usageReports.allow() else usageReports.turnOff()
                                },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            localizedString("Send Usage Reports"),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Switch(
                            checked = consent.acceptedVersion != null,
                            onCheckedChange = null,
                            colors = usageSwitchColors(),
                        )
                    }
                }
                UsageSection(footer = localizedString(
                    "Turning this off stops sending and erases this week’s tallies. Reports already sent can’t be recalled or deleted.",
                )) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 54.dp)
                            .clickable(onClick = onSeeWhatsSent),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            localizedString("See What’s Sent"),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Image(
                            painter = painterResource(R.drawable.ic_hermex_chevron_right),
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Every field of a usage report, grouped like the wire format (#1659), ported from iOS
 * `UsageReportPreview`. Before consent it is a labelled example: real device, server and
 * report values, sample weekly counts. After consent it is this week so far, from the builder
 * the sender uses.
 */
@Composable
private fun UsageReportPreviewContent(
    usageReports: UsageReports,
    onBack: () -> Unit,
    asking: Boolean = false,
) {
    val consent by usageReports.consent.collectAsStateWithLifecycle()
    val acceptedVersion = consent.acceptedVersion
    val isExample = acceptedVersion == null
    var report by remember { mutableStateOf<UsageReport?>(null) }
    var resumeGeneration by remember { mutableStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeGeneration++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // A return to the app may be in a new week, which the foreground send has just rolled over.
    LaunchedEffect(acceptedVersion, resumeGeneration) {
        val preview = usageReports.preview(asking = asking)
        coroutineContext.ensureActive()
        report = preview
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            UsagePageHeader(title = localizedString("What’s Sent"), onBack = onBack)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                if (isExample) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFFFFE000))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(
                            localizedString(
                                "Example report. Nothing is recorded until you allow usage reports. This device, Servers and Report show real values; the weekly counts are samples.",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.Black,
                        )
                    }
                } else {
                    val intro = if (asking) {
                        localizedString("This week so far, in the newer format. Until you allow it, Hermex keeps sending the summary you already allowed.")
                    } else {
                        localizedString("This week so far, built by the same code that sends it. It goes to the developer the first time you open Hermex after the week ends (Monday, UTC).")
                    }
                    Text(
                        text = intro,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }

                report?.let { value -> UsageReportSections(value, isExample) }

                UsageSection(
                    title = localizedString("Added when it arrives"),
                    footer = localizedString("The collector adds these two. It never stores your IP address."),
                ) {
                    UsageValueRow(localizedString("Arrival day"), localizedString("The UTC day"))
                    UsageValueRow(localizedString("Country"), localizedString("From the connection"))
                }
            }
        }
    }
}

@Composable
private fun UsageReportSections(report: UsageReport, isExample: Boolean) {
    UsageSection(title = localizedString("Report")) {
        UsageValueRow(localizedString("Week"), report.week)
        UsageValueRow(
            localizedString("Channel"),
            if (report.channel == UsageReport.Channel.Testflight) "TestFlight" else "Google Play",
        )
        UsageValueRow(localizedString("App version"), report.appVersion)
        UsageValueRow(localizedString("Android version"), report.osVersion)
        UsageValueRow(localizedString("Format"), report.v.toString())
    }

    UsageSection(title = localizedString("This device")) {
        UsageValueRow(localizedString("Device model"), report.deviceModel)
        UsageValueRow(localizedString("Language"), report.language)
        UsageValueRow(localizedString("Region"), report.region)
        UsageValueRow(localizedString("Install day"), report.installDay)
    }

    UsageSection(
        title = localizedString("Servers"),
        footer = localizedString("Kinds, gateways and release numbers only. A custom version string shows as other."),
    ) {
        UsageValueRow(localizedString("Hermes"), report.servers.hermes.toString())
        UsageValueRow("webui", report.servers.webui.toString())
        report.servers.versions.forEach { server ->
            UsageValueRow(
                if (server.kind == ServerKind.Dashboard) localizedString("Hermes version") else localizedString("webui version"),
                server.version,
            )
            server.gateway?.let { gateway ->
                UsageValueRow(
                    if (server.kind == ServerKind.Dashboard) {
                        localizedString("Hermes gateway")
                    } else {
                        localizedString("webui gateway")
                    },
                    gateway.wireValue,
                )
            }
        }
    }

    UsageSection(title = localizedString("This week"), sample = isExample) {
        UsageValueRow(localizedString("Days active"), report.daysActive.toString())
        UsageValueRow(localizedString("Completed responses"), report.completedResponses.toString())
        UsageValueRow(
            localizedString("First report of the month"),
            if (report.firstReportOfMonth) localizedString("Yes") else localizedString("No"),
        )
    }

    UsageSection(title = localizedString("Features used this week"), sample = isExample) {
        UsageFeature.entries.forEach { feature ->
            val used = feature in report.features.used
            val usedLabel = localizedString("Used")
            val notUsedLabel = localizedString("Not used")
            UsageValueRow(
                label = localizedString(feature.titleKey),
                value = if (used) usedLabel else "–",
                valueAccessibility = if (used) usedLabel else notUsedLabel,
            )
        }
    }

    UsageSection(title = localizedString("Settings")) {
        UsageValueRow(
            localizedString("Push notifications"),
            if (report.settings.pushEnabled) localizedString("On") else localizedString("Off"),
        )
        UsageValueRow(
            localizedString("App lock"),
            if (report.settings.appLock) localizedString("On") else localizedString("Off"),
        )
    }

    UsageSection(title = localizedString("Cards"), sample = isExample) {
        UsageValueRow(
            localizedString("Tip card"),
            cardSummary(
                report.cards.tip,
                shown = localizedString("Shown"),
                notShown = localizedString("Not shown"),
                closed = localizedString("closed"),
                linkOpened = localizedString("link opened"),
            ),
        )
        UsageValueRow(
            localizedString("Star card"),
            cardSummary(
                report.cards.star,
                shown = localizedString("Shown"),
                notShown = localizedString("Not shown"),
                closed = localizedString("closed"),
                linkOpened = localizedString("link opened"),
            ),
        )
    }
}

private fun cardSummary(
    card: UsageCardTally,
    shown: String,
    notShown: String,
    closed: String,
    linkOpened: String,
): String {
    val parts = mutableListOf(if (card.shown) shown else notShown)
    if (card.dismissed) parts += closed
    if (card.linkOpened) parts += linkOpened
    return ListFormatter.getInstance().format(parts)
}

@Composable
private fun UsagePageHeader(title: String, onBack: () -> Unit) {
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
            title,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun UsageSection(
    title: String? = null,
    sample: Boolean = false,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (title != null) {
            Row(
                modifier = Modifier.padding(start = 8.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title.uppercase(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.secondary,
                )
                if (sample) {
                    Text(
                        text = localizedString("Sample"),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .hermexGlass(
                    shape = RoundedCornerShape(18.dp),
                    castsShadow = false,
                    surfaceLevel = HermexSurfaceLevel.Raised,
                )
                .padding(horizontal = 16.dp, vertical = 8.dp),
            content = content,
        )
        if (footer != null) {
            Text(
                text = footer,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
    }
}

@Composable
private fun UsageValueRow(
    label: String,
    value: String,
    valueAccessibility: String? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = value,
            modifier = Modifier
                .weight(1f)
                .then(
                    if (valueAccessibility != null) {
                        Modifier.semantics { contentDescription = valueAccessibility }
                    } else {
                        Modifier
                    },
                ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun usageSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = Color(0xFF34C759),
    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
    uncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant,
)
