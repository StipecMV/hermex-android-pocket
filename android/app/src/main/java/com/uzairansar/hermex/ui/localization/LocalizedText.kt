package com.uzairansar.hermex.ui.localization

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource

internal fun Context.localizedString(englishText: String): String {
    val resourceId = AndroidLocalizationCatalog.resourceId(englishText) ?: return englishText
    return getString(resourceId)
}

@Composable
internal fun localizedString(englishText: String): String {
    val resourceId = AndroidLocalizationCatalog.resourceId(englishText) ?: return englishText
    return stringResource(resourceId)
}

/** The non-composable twin of the plural helper, for callbacks and notification text. */
internal fun Context.localizedPluralString(
    englishTemplate: String,
    quantity: Int,
    vararg arguments: Any?,
): String {
    val resourceId = AndroidLocalizationCatalog.pluralResourceId(englishTemplate)
    if (resourceId == null) {
        return substitutePlaceholders(localizedString(englishTemplate), listOf(quantity) + arguments.asList())
    }
    val localized = resources.getQuantityString(resourceId, quantity, quantity)
    if (arguments.isEmpty()) return localized
    return substitutePlaceholders(localized, arguments.asList())
}

@Composable
internal fun localizedString(englishTemplate: String, vararg arguments: Any?): String {
    val localizedTemplate = localizedString(englishTemplate)
    if (arguments.isEmpty()) return localizedTemplate
    return substitutePlaceholders(localizedTemplate, arguments.asList())
}

@Composable
internal fun localizedStringFormat(englishTemplate: String, vararg arguments: Any?): String {
    val localizedTemplate = localizedString(englishTemplate)
    return substitutePlaceholders(localizedTemplate, arguments.asList())
}

@Composable
internal fun localizedPluralString(englishTemplate: String, quantity: Int): String =
    localizedPluralString(englishTemplate, quantity, *emptyArray())

/**
 * A plural catalogue key whose sentence also reads [arguments] after its leading count: the plural
 * resource fills the `%lld` with [quantity] and [arguments] fill the placeholders left in order
 * (iOS `String(localized: "\(count) … \(name)")` interpolation, #393).
 */
@Composable
internal fun localizedPluralString(englishTemplate: String, quantity: Int, vararg arguments: Any?): String {
    val resourceId = AndroidLocalizationCatalog.pluralResourceId(englishTemplate)
    if (resourceId == null) {
        return substitutePlaceholders(localizedString(englishTemplate), listOf(quantity) + arguments.asList())
    }
    val localized = pluralStringResource(resourceId, quantity, quantity)
    if (arguments.isEmpty()) return localized
    return substitutePlaceholders(localized, arguments.asList())
}

/**
 * Fills the template's placeholders from [arguments]. Positional placeholders (`%1$d`, `%2$s`,
 * `%2$@`, `%1$lld` — Android format strings and the iOS catalog's own positional forms) read the
 * argument at their index, so a translation may reorder them (#561: Japanese and Chinese put the
 * server name before the chat count); unqualified iOS placeholders (`%lld`, `%@`, `%d`, `%s`)
 * consume the arguments left to right, as before.
 */
private fun substitutePlaceholders(localizedTemplate: String, arguments: List<Any?>): String {
    var nextArgument = 0
    return IOS_FORMAT_PLACEHOLDER.replace(localizedTemplate) { match ->
        val position = match.groupValues[1]
        val index = if (position.isEmpty()) nextArgument++ else position.toInt() - 1
        arguments.getOrNull(index)?.toString().orEmpty()
    }
}

private val IOS_FORMAT_PLACEHOLDER = Regex("%(?:(\\d+)\\$)?(?:lld|ld|d|s|@)")
