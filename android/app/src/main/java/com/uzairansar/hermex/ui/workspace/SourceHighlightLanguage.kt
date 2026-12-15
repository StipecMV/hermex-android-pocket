package com.uzairansar.hermex.ui.workspace

/**
 * Which grammar, if any, a workspace file gets.
 *
 * Port of iOS `SourceHighlightLanguage` (`SourceHighlighter.swift`): the server's
 * `language` wins when the highlighter knows it, the path extension is the fallback.
 * The supported/alias tables match iOS `MarkdownHighlightPolicy` so language
 * resolution behaves the same; [grammarName] then maps to a Prism4j grammar that
 * ships with the app (already a dependency for chat code highlighting).
 */
object SourceHighlightLanguage {
    /** Extensions Markdown fences never use, mapped onto grammar names. */
    private val extensionAliases = mapOf(
        "bash" to "bash",
        "cc" to "cpp",
        "cjs" to "javascript",
        "cxx" to "cpp",
        "h" to "c",
        "hpp" to "cpp",
        "mjs" to "javascript",
        "plist" to "xml",
    )

    /** iOS `MarkdownHighlightPolicy.highlightrLanguages` plus `swift`. */
    val supported: Set<String> = setOf(
        "bash",
        "c",
        "cpp",
        "css",
        "go",
        "html",
        "java",
        "javascript",
        "json",
        "kotlin",
        "markdown",
        "objectivec",
        "python",
        "ruby",
        "rust",
        "scss",
        "sql",
        "swift",
        "toml",
        "typescript",
        "xml",
        "yaml",
    )

    private val languageAliases = mapOf(
        "c++" to "cpp",
        "htm" to "html",
        "js" to "javascript",
        "jsx" to "javascript",
        "jsonc" to "json",
        "kt" to "kotlin",
        "m" to "objectivec",
        "md" to "markdown",
        "mm" to "objectivec",
        "objc" to "objectivec",
        "py" to "python",
        "rb" to "ruby",
        "rs" to "rust",
        "sh" to "bash",
        "shell" to "bash",
        "ts" to "typescript",
        "tsx" to "typescript",
        "yml" to "yaml",
        "zsh" to "bash",
    )

    fun normalizedLanguage(from: String?): String? {
        val token = from?.trim()
            ?.split(Regex("\\s+"))
            ?.firstOrNull()
            ?.lowercase()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        return languageAliases[token] ?: token
    }

    fun resolve(path: String, serverLanguage: String?): String? {
        val extension = path
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .substringAfterLast('.', missingDelimiterValue = "")
        val candidates = listOfNotNull(serverLanguage, extension)
        for (candidate in candidates) {
            val lowered = candidate.lowercase()
            val normalized = extensionAliases[lowered] ?: normalizedLanguage(lowered)
            if (normalized != null && normalized in supported) return normalized
        }
        return null
    }

    /**
     * The Prism4j grammar used to tokenize a resolved language, or null when the
     * bundled grammars cannot highlight it (it then draws as plain text).
     */
    fun grammarName(language: String): String? = when (language) {
        "c", "cpp", "css", "go", "java", "javascript", "json", "kotlin",
        "markdown", "python", "sql", "swift", "yaml" -> language
        "html", "xml" -> "markup"
        // Prism's TypeScript/SCSS grammars are supersets of these; the bundled
        // Prism4j grammars only ship the base ones.
        "typescript" -> "javascript"
        "scss" -> "css"
        "bash", "objectivec", "ruby", "rust", "toml" -> null
        else -> null
    }
}
