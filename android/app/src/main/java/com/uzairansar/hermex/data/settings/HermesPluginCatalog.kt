package com.uzairansar.hermex.data.settings

import com.uzairansar.hermex.core.model.HermesCompatibility
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import kotlinx.serialization.json.JsonObject

/**
 * One entry of the host's plugin catalog (iOS `HermesCatalogEntry`, `HermesPluginCatalog.swift:5-93`),
 * decoded tolerantly. Catalog data comes only from the host. `name` is what an install sends.
 */
data class HermesCatalogEntry(
    val name: String,
    val title: String,
    val repo: String,
    /** The full reviewed commit, which an install sends. */
    val pin: String,
    /** The short form the review shows. */
    val commit: String,
    val tier: Tier,
    val category: String,
    val maintainer: String,
    val version: String,
    /** The description before its `Disclosure:` marker. */
    val summary: String,
    /** The reviewer's disclosure, word for word. */
    val disclosure: String?,
    val requiresHermes: String,
    /** The banner and screenshots this app may fetch, as HTTPS GitHub URLs. */
    val image: String?,
    val screenshots: List<String>,
    /** Everything search looks through, lowercased once because the catalog runs to about a thousand rows. */
    val searchText: String,
    val platforms: List<String>,
    val requiredKeys: List<String>,
    val knownIssues: List<String>,
) {
    /** An unknown tier reads as community, the one the review warns about most. */
    enum class Tier {
        Official, Verified, Community;

        companion object {
            fun from(raw: String?): Tier = when (raw) {
                "official" -> Official
                "verified" -> Verified
                else -> Community
            }
        }
    }

    val id: String get() = name
    val needsDesktop: Boolean get() = category == "desktop"

    /** The repository as `owner/name` when it's on GitHub, otherwise as the host gave it. */
    val source: String get() = repo.replace("https://github.com/", "")

    /**
     * Whether a host on [hostVersion] is too old for this entry. An unreadable version on either
     * side isn't a reason to refuse: the host checks the manifest itself.
     */
    fun isTooNew(hostVersion: String?): Boolean {
        val host = HermesCompatibility.release(hostVersion) ?: return false
        if (!requiresHermes.startsWith(">=")) return false
        val parts = requiresHermes.drop(2).split('.').map { it.toIntOrNull() }
        if (parts.isEmpty() || parts.any { it == null }) return false
        val needed = parts.filterNotNull() + List(maxOf(0, 3 - parts.size)) { 0 }
        for (index in 0 until minOf(host.size, needed.size)) {
            if (host[index] != needed[index]) return host[index] < needed[index]
        }
        return host.size < needed.size
    }

    /** The minimum release as the review names it, without the host's `>=`. */
    val minimumHermes: String get() = requiresHermes.dropWhile { !it.isDigit() }

    companion object {
        fun from(row: JsonObject): HermesCatalogEntry? {
            val name = row.text("name")?.takeIf { it.isNotEmpty() } ?: return null
            val rawTitle = row.text("title").orEmpty()
            val pin = row.text("sha").orEmpty()
            val (summary, disclosure) = splitDescription(row.text("description").orEmpty())
            val title = if (rawTitle.isEmpty()) name else rawTitle
            val maintainer = row.text("maintainer").orEmpty()
            val category = row.text("category").orEmpty()
            val capabilities = row.fields("capabilities").asObjectOrEmpty()
            return HermesCatalogEntry(
                name = name,
                title = title,
                repo = row.text("repo").orEmpty(),
                pin = pin,
                commit = row.text("sha_short") ?: pin.take(7),
                tier = Tier.from(row.text("tier")),
                category = category,
                maintainer = maintainer,
                version = row.text("version").orEmpty(),
                summary = summary,
                disclosure = disclosure,
                requiresHermes = row.text("requires_hermes").orEmpty(),
                image = PluginCatalogImageRule.url(row.text("image")),
                screenshots = (row.list("screenshots") ?: emptyList()).mapNotNull { element ->
                    PluginCatalogImageRule.url(element.textValue())
                },
                searchText = listOf(name, title, summary, maintainer, category).joinToString(" ").lowercase(),
                platforms = (row.list("platforms") ?: emptyList()).mapNotNull { it.textValue() },
                requiredKeys = (capabilities.list("requires_env") ?: emptyList()).mapNotNull { it.textValue() },
                knownIssues = (row.list("known_issues") ?: emptyList()).mapNotNull { it.textValue() },
            )
        }

        /** Splits at the same `Disclosure:` or `Disclosure —` marker upstream reads. */
        private fun splitDescription(description: String): Pair<String, String?> {
            val text = description.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
            val marker = Regex("\\bDisclosure\\s*[:—]\\s*").find(text)
                ?: return text.trim() to null
            val disclosure = text.substring(marker.range.last + 1)
            return text.substring(0, marker.range.first).trim() to disclosure.takeIf { it.isNotEmpty() }
        }
    }
}

/**
 * Which catalog images may be fetched: HTTPS on a GitHub host, matching upstream's allowlist. SVGs
 * are skipped; a GIF shows its first frame (iOS `PluginCatalogImageRule`).
 */
object PluginCatalogImageRule {
    fun url(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = false)) return null
        val host = uri.host?.lowercase() ?: return null
        if (host != "github.com" && host != "githubusercontent.com" && !host.endsWith(".githubusercontent.com")) return null
        val extension = uri.path.orEmpty().substringAfterLast('/', "").substringAfterLast('.', "").lowercase()
        if (extension == "svg") return null
        return raw
    }
}

/** One group of the Discover list. */
data class PluginDiscoverGroup(
    val tier: HermesCatalogEntry.Tier,
    val entries: List<HermesCatalogEntry>,
)

/**
 * The host's catalog, held in memory while the Plugins screen is open and never written to disk
 * (iOS `HermesPluginCatalog`).
 */
class HermesPluginCatalog(reply: JsonObject) {
    val entries: Map<String, HermesCatalogEntry>
    /** Official, then Verified, then Community, each in the host's order. */
    private val ordered: List<HermesCatalogEntry>
    /** Why Nous took a name out of the catalog, by name. */
    val removalReasons: Map<String, String>

    init {
        val rows = (reply.list("entries") ?: emptyList()).mapNotNull { element ->
            (element as? JsonObject)?.let(HermesCatalogEntry::from)
        }
        val byName = LinkedHashMap<String, HermesCatalogEntry>()
        rows.forEach { entry -> if (!byName.containsKey(entry.name)) byName[entry.name] = entry }
        entries = byName
        ordered = HermesCatalogEntry.Tier.entries.flatMap { tier -> rows.filter { it.tier == tier } }
        val reasons = LinkedHashMap<String, String>()
        (reply.list("removed") ?: emptyList()).forEach { element ->
            val row = element as? JsonObject ?: return@forEach
            val name = row.text("name") ?: return@forEach
            if (!reasons.containsKey(name)) reasons[name] = row.text("reason").orEmpty()
        }
        removalReasons = reasons
    }

    /** The categories to filter by: the usual ones in a set order, then any others the host adds. */
    val categories: List<String>
        get() {
            val known = listOf("tools", "memory", "web", "models", "voice", "automation", "platform", "general", "desktop")
            val present = ordered.map { it.category }.filter { it.isNotEmpty() }.toSet()
            return known.filter { it in present } + present.filter { it !in known }.sorted()
        }

    /**
     * The entries a search and category leave, by tier. Desktop plugins need Hermes Desktop, so
     * they show only under their own category and in search.
     */
    fun groups(query: String, category: String?): List<PluginDiscoverGroup> {
        val needle = query.trim().lowercase()
        val shown = ordered.filter { entry ->
            if (category != null && entry.category != category) return@filter false
            if (entry.needsDesktop && category == null && needle.isEmpty()) return@filter false
            needle.isEmpty() || entry.searchText.contains(needle)
        }
        return HermesCatalogEntry.Tier.entries.mapNotNull { tier ->
            val matches = shown.filter { it.tier == tier }
            if (matches.isEmpty()) null else PluginDiscoverGroup(tier = tier, entries = matches)
        }
    }
}

/**
 * What the install field holds, which accepts everything a person might paste: a repository or
 * URL, a catalog name, `hermes plugins install <name>`, or a `hermes://plugin/install` link.
 * Whatever a link asks for, the review still decides, so its `force` and `enable` are ignored
 * (iOS `PluginInstallInput`, `HermesPluginCatalog.swift:161-203`).
 */
sealed interface PluginInstallInput {
    data object Empty : PluginInstallInput
    data class CatalogName(val name: String) : PluginInstallInput
    data class Repo(val identifier: String) : PluginInstallInput
    data object Invalid : PluginInstallInput

    companion object {
        private val CATALOG_NAME = Regex("^[a-z0-9_-]{1,64}$")
        private const val COMMAND = "hermes plugins install "

        fun parse(raw: String): PluginInstallInput {
            var text = raw.trim()
            if (text.isEmpty()) return Empty
            if (text.startsWith("hermes://")) return link(text)
            if (text.startsWith(COMMAND)) {
                // Flags such as `--force` are left to the review.
                val target = text.substring(COMMAND.length)
                    .split(Regex("\\s+"))
                    .firstOrNull { it.isNotEmpty() && !it.startsWith("-") }
                    ?: return Invalid
                text = target
            }
            if (text.any { it.isWhitespace() }) return Invalid
            return if (text.contains('/') || text.contains(':')) {
                Repo(text)
            } else {
                if (isCatalogName(text)) CatalogName(text) else Invalid
            }
        }

        private fun link(text: String): PluginInstallInput {
            val uri = runCatching { URI(text) }.getOrNull() ?: return Invalid
            if (!uri.host.equals("plugin", ignoreCase = true) || uri.path != "/install") return Invalid
            val query = queryItems(uri.rawQuery)
            query["catalog"]?.trim()?.let { name ->
                if (isCatalogName(name)) return CatalogName(name)
            }
            query["repo"]?.trim()?.let { repo ->
                if (repo.isNotEmpty() && repo.none { it.isWhitespace() }) return Repo(repo)
            }
            return Invalid
        }

        private fun queryItems(rawQuery: String?): Map<String, String> {
            if (rawQuery.isNullOrEmpty()) return emptyMap()
            val items = LinkedHashMap<String, String>()
            rawQuery.split('&').forEach { pair ->
                if (pair.isEmpty()) return@forEach
                val name = pair.substringBefore('=')
                val value = pair.substringAfter('=', missingDelimiterValue = "")
                val decodedName = runCatching { URLDecoder.decode(name, StandardCharsets.UTF_8.name()) }.getOrDefault(name)
                val decodedValue = runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }.getOrDefault(value)
                if (!items.containsKey(decodedName)) items[decodedName] = decodedValue
            }
            return items
        }

        /** Upstream's bare `[a-z0-9_-]` token, so a link can't pass a repository off as a catalog name. */
        private fun isCatalogName(text: String): Boolean = CATALOG_NAME.matches(text)
    }
}
