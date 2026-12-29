package com.uzairansar.hermex.ui.shared

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.data.preferences.ModelFavoriteKey
import com.uzairansar.hermex.data.preferences.favoriteKeyOrNull
import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.core.model.ProfileSummary
import com.uzairansar.hermex.core.model.ProviderSummary
import com.uzairansar.hermex.data.preferences.displayModelTitle
import com.uzairansar.hermex.data.preferences.modelIdentifier
import com.uzairansar.hermex.data.preferences.normalizedProvider
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.theme.HermexCardShape
import java.util.Locale

/**
 * Stable per-row key for group metadata such as [SharedModelPickerGroup.unavailableReasons]
 * (same identity [ModelPickerSelection.isSelected] compares: model id plus provider).
 */
fun ModelSummary.pickerRowKey(): String =
    "${modelIdentifier.orEmpty()}|${normalizedProvider.orEmpty()}".lowercase(Locale.US)

/** A group of models rendered by the shared picker surface. */
data class SharedModelPickerGroup(
    val id: String,
    val title: String,
    val providerId: String?,
    val models: List<ModelSummary>,
    val allowsDelete: Boolean = false,
    /** Open on first draw while the search is blank (Favorites, #664); the header still toggles. */
    val expandedByDefault: Boolean = false,
    /** Rows keyed by [pickerRowKey] that stay visible but disabled with this short reason. */
    val unavailableReasons: Map<String, String> = emptyMap(),
)

data class SharedModelProviderChoice(
    val id: String,
    val name: String,
)

/**
 * Pure selection/mapping policy shared by the composer model picker,
 * Settings > Default Model and the Default Profile sheet.
 *
 * Keeping this out of the composables is what makes the list, grouping,
 * selected state and "system default" handling identical everywhere, and
 * testable without Compose.
 */
object ModelPickerSelection {
    /**
     * A model is selected when the identifier matches and the target either
     * has no provider (a bare model ID / server default) or the providers
     * agree. Comparisons are case-insensitive: servers normalize provider and
     * model identifiers, the UI must not care about casing.
     */
    fun isSelected(model: ModelSummary, selected: ModelSummary?): Boolean {
        val selectedId = selected?.modelIdentifier ?: return false
        return isSelected(model, selectedId, selected.normalizedProvider)
    }

    fun isSelected(model: ModelSummary, modelId: String?, providerId: String?): Boolean {
        val modelIdentifier = model.modelIdentifier ?: return false
        val targetId = modelId?.trim()?.takeIf { it.isNotBlank() } ?: return false
        if (!modelIdentifier.equals(targetId, ignoreCase = true)) return false
        val targetProvider = providerId?.trim()?.takeIf { it.isNotBlank() } ?: return true
        return model.normalizedProvider?.equals(targetProvider, ignoreCase = true) == true
    }

    /** Settings/Profiles "Server Default" entry: the server picks on its own. */
    fun isSystemDefault(model: ModelSummary, defaultModel: String?, defaultModelProvider: String?): Boolean =
        isSelected(model, defaultModel, defaultModelProvider)

    fun matchesQuery(model: ModelSummary, query: String): Boolean {
        val normalizedQuery = query.trim()
        if (normalizedQuery.isBlank()) return true
        return listOfNotNull(model.displayModelTitle, model.modelIdentifier, model.normalizedProvider)
            .any { value -> value.contains(normalizedQuery, ignoreCase = true) }
    }

    /** Resolves the currently selected catalog model, or null when the current
     *  model is missing from the list (bare custom ID, stale value). */
    fun resolveSelected(models: List<ModelSummary>, modelId: String?, providerId: String?): ModelSummary? =
        models.firstOrNull { isSelected(it, modelId, providerId) }

    /**
     * The one row a selection marks (#676). A target that names a provider marks only that
     * provider's row; a target without one (a bare model id) marks the first catalog row with
     * that identifier — never every same-named provider row, which showed two ✓ for one model
     * name across opencode-go / opencode-zen. Falls back to the target's own key so a favorite
     * row still carries the ✓ while the catalog is still loading.
     */
    fun selectedRowKey(models: List<ModelSummary>, selected: ModelSummary?): ModelFavoriteKey? {
        selected ?: return null
        val targetId = selected.modelIdentifier ?: return null
        val targetProvider = selected.normalizedProvider
        // #690: a provider that names no catalog row (a host alias like `opencode`, a renamed
        // provider) still marks one row — the first with that identifier — instead of none.
        val row = models.firstOrNull { model -> isSelected(model, targetId, targetProvider) }
            ?: models.firstOrNull { model -> isSelected(model, targetId, null) }
        return row?.favoriteKeyOrNull() ?: selected.favoriteKeyOrNull()
    }

    fun providerDisplayNames(providers: List<ProviderSummary>): Map<String, String> =
        providers.mapNotNull { provider ->
            val id = provider.id?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            id.lowercase(Locale.US) to (provider.name?.trim()?.takeIf { it.isNotBlank() } ?: id)
        }.toMap()

    /**
     * Groups the catalog by provider, filtered by [query], using the provider
     * display name the server reports (falling back to its ID). Groups with no
     * matching models disappear.
     */
    fun groups(
        models: List<ModelSummary>,
        providers: List<ProviderSummary>,
        query: String,
        idPrefix: String = "model-group",
    ): List<SharedModelPickerGroup> {
        val providerNames = providerDisplayNames(providers)
        val grouped = linkedMapOf<String, MutableList<ModelSummary>>()
        val providerIds = linkedMapOf<String, String?>()

        models.forEach { model ->
            if (!matchesQuery(model, query)) return@forEach
            val providerId = model.normalizedProvider
            val key = providerId?.lowercase(Locale.US) ?: "default"
            grouped.getOrPut(key) { mutableListOf() } += model
            providerIds.putIfAbsent(key, providerId)
        }

        return grouped.map { (key, groupModels) ->
            val providerId = providerIds[key]
            SharedModelPickerGroup(
                id = "$idPrefix-$key",
                title = providerId?.let { providerNames[it.lowercase(Locale.US)] ?: it } ?: "Models",
                providerId = providerId,
                models = groupModels,
            )
        }
    }

    fun providerChoices(models: List<ModelSummary>, providers: List<ProviderSummary>): List<SharedModelProviderChoice> {
        val names = providerDisplayNames(providers)
        val seen = linkedSetOf<String>()
        val choices = mutableListOf<SharedModelProviderChoice>()
        models.forEach { model ->
            val providerId = model.normalizedProvider ?: return@forEach
            val key = providerId.lowercase(Locale.US)
            if (seen.add(key)) {
                choices += SharedModelProviderChoice(id = providerId, name = names[key] ?: providerId)
            }
        }
        return choices
    }
}

/** Shared selection rule for the Default Profile sheet. */
object ProfilePickerSelection {
    fun isSelected(profile: ProfileSummary, activeProfile: String?): Boolean {
        val target = activeProfile?.trim()?.takeIf { it.isNotBlank() } ?: return false
        val name = profile.name?.trim()?.takeIf { it.isNotBlank() } ?: return false
        return name.equals(target, ignoreCase = true)
    }

    /** The profile the server would use on its own — the "Server Default" badge. */
    fun serverDefault(profiles: List<ProfileSummary>): ProfileSummary? =
        profiles.firstOrNull { it.isDefault == true }
}

@Composable
fun SharedPickerSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    enabled: Boolean = true,
    testTag: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        placeholder = { Text(localizedString(placeholder)) },
        singleLine = true,
        enabled = enabled,
        shape = HermexCardShape,
    )
}

@Composable
fun SharedPickerEmptyState(text: String) {
    Text(
        localizedString(text),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 24.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.secondary,
    )
}

/**
 * The one row geometry used by every picker surface: 24dp checkmark gutter,
 * body-text title, optional details line, optional trailing content.
 */
@Composable
fun SharedPickerRow(
    title: String,
    details: String?,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(HermexCardShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (selected) "\u2713" else "",
            modifier = Modifier.width(24.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
        )
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!details.isNullOrBlank()) {
                Text(
                    details,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) trailing()
    }
}

@Composable
fun SharedPickerGroupHeader(
    title: String,
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (expanded) "\u2304" else "\u203a",
            modifier = Modifier.width(18.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary,
        )
        Text(
            title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            count.toString(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
}

/**
 * The shared model picker body. Both the composer sheet and Settings > Default
 * Model render exactly this: same search field, grouping, collapse behaviour,
 * selected pill and empty states. Everything surface-specific is injected:
 * [header] (custom-model entry), [rowTrailing] (favorite/delete), [errorMessage],
 * [isBusy] and the selection predicate.
 */
@Composable
fun SharedModelPickerSurface(
    query: String,
    onQueryChange: (String) -> Unit,
    groups: List<SharedModelPickerGroup>,
    hasCatalogModels: Boolean,
    isSelected: (ModelSummary) -> Boolean,
    onSelect: (ModelSummary) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    errorMessage: String? = null,
    loadingLabel: String? = null,
    searchPlaceholder: String = "Search models",
    searchTestTag: String? = null,
    listTestTag: String = "model_picker_list",
    emptyMessage: String = "No models available.",
    emptySearchMessage: String = "No models match the search.",
    header: (@Composable () -> Unit)? = null,
    rowTrailing: (@Composable (ModelSummary, Boolean) -> Unit)? = null,
) {
    var expandedGroupIds by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var collapsedDefaultGroupIds by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var collapsedSearchGroupIds by rememberSaveable { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(query) {
        collapsedSearchGroupIds = emptySet()
    }

    Column(modifier.fillMaxSize()) {
        SharedPickerSearchField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = searchPlaceholder,
            enabled = enabled,
            testTag = searchTestTag,
        )
        errorMessage?.let {
            Text(
                it,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        loadingLabel?.let {
            Text(
                localizedString(it),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag(listTestTag),
        ) {
            if (header != null) {
                item("custom-model-entry") {
                    header()
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            when {
                !hasCatalogModels && groups.isEmpty() -> item("empty-models") {
                    SharedPickerEmptyState(emptyMessage)
                }
                groups.isEmpty() -> item("empty-search") {
                    SharedPickerEmptyState(emptySearchMessage)
                }
                else -> groups.forEach { group ->
                    val expanded = if (query.isBlank()) {
                        if (group.expandedByDefault) {
                            group.id !in collapsedDefaultGroupIds
                        } else {
                            group.id in expandedGroupIds
                        }
                    } else {
                        group.id !in collapsedSearchGroupIds
                    }
                    item("header-${group.id}") {
                        SharedPickerGroupHeader(
                            title = group.title,
                            count = group.models.size,
                            expanded = expanded,
                            onToggle = {
                                if (query.isBlank()) {
                                    if (group.expandedByDefault) {
                                        collapsedDefaultGroupIds = if (expanded) {
                                            collapsedDefaultGroupIds + group.id
                                        } else {
                                            collapsedDefaultGroupIds - group.id
                                        }
                                    } else {
                                        expandedGroupIds = if (expanded) expandedGroupIds - group.id else expandedGroupIds + group.id
                                    }
                                } else {
                                    collapsedSearchGroupIds = if (expanded) {
                                        collapsedSearchGroupIds + group.id
                                    } else {
                                        collapsedSearchGroupIds - group.id
                                    }
                                }
                            },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    if (expanded) {
                        items(
                            group.models,
                            key = { model -> "model-${group.id}-${model.modelIdentifier ?: model.hashCode()}-${model.normalizedProvider ?: ""}" },
                        ) { model ->
                            val unavailableReason = group.unavailableReasons[model.pickerRowKey()]
                            SharedPickerRow(
                                title = model.displayModelTitle,
                                details = listOfNotNull(
                                    model.modelIdentifier?.takeIf { it != model.displayModelTitle },
                                    model.normalizedProvider,
                                    unavailableReason?.let { reason -> localizedString(reason) },
                                ).joinToString(" - ").takeIf { it.isNotBlank() },
                                selected = isSelected(model),
                                enabled = enabled && unavailableReason == null,
                                onClick = { onSelect(model) },
                                trailing = rowTrailing?.let { trailing ->
                                    { trailing(model, group.allowsDelete) }
                                },
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(start = 52.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
