package com.uzairansar.hermex.ui.git

/**
 * Anchors a tool call's path inside the repository root, mirroring iOS
 * `HermesGitClient.rowPath(_:folder:root:)` (#1868). A path that cannot be placed inside
 * either the root or the folder's root-relative spelling is refused (null) so the turn recap
 * never draws or opens a same-named file at the repository root through a renamed symlink.
 */
object GitRowPathPolicy {
    fun rowPath(path: String, folder: String, root: String): String? {
        val target = canonicalAlias(components(if (path.startsWith("/")) path else "$folder/$path"))
        val rootParts = canonicalAlias(components(root))
        val folderParts = canonicalAlias(components(folder))
        val folderSpelling = (minOf(rootParts.size, folderParts.size) downTo 1)
            .map { folderParts.take(it) }
            .firstOrNull { candidate ->
                rootParts.takeLast(candidate.size) == candidate
            }
        for (base in listOfNotNull(rootParts, folderSpelling)) {
            if (target.size > base.size && target.take(base.size) == base) {
                return target.drop(base.size).joinToString("/")
            }
        }
        return null
    }

    /** `/private/tmp` and `/private/var` alias their short spellings. */
    private fun canonicalAlias(parts: List<String>): List<String> {
        if (parts.size < 2 || parts[0] != "private" || (parts[1] != "tmp" && parts[1] != "var")) {
            return parts
        }
        return parts.drop(1)
    }

    private fun components(path: String): List<String> {
        val parts = mutableListOf<String>()
        for (part in path.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts += part
            }
        }
        return parts
    }
}
