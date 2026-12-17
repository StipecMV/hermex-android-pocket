package com.uzairansar.hermex.core.model

import java.net.URI
import java.util.Locale

/**
 * A link to a file in the session workspace, the way an agent writes it in chat: a
 * `file:` or `sandbox:` URL, an absolute path under the workspace, or a `./`, `../`, or `~/`
 * path, each with an optional `:line[:column]` suffix or `#L12[C3]` fragment.
 *
 * `path` is workspace-relative and `/`-joined, the same identity the file tree and
 * `WorkspaceEntry` use. Ported 1:1 from iOS `Features/Workspace/FileReference.swift`
 * (v2.5.0, #1714).
 */
data class FileReference(
    val path: String,
    val line: Int? = null,
    val column: Int? = null,
) {
    val id: String
        get() = label

    val name: String
        get() = path.split('/').lastOrNull()?.takeIf { it.isNotEmpty() } ?: path

    val label: String
        get() = when {
            line == null -> name
            column == null -> "$name:$line"
            else -> "$name:$line:$column"
        }

    companion object {
        fun absoluteMediaPath(
            destination: String,
            workspaceRoot: String?,
            resolvesBarePaths: Boolean = false,
        ): String? {
            var normalized = destination.trim()
            if (normalized.startsWith("<") && normalized.endsWith(">") && normalized.length >= 2) {
                normalized = normalized.drop(1).dropLast(1)
            }
            val bare = resolvesBarePaths && !normalized.contains(":") && !normalized.startsWith("#")
            val target = fileTarget(normalized)
                ?: (if (bare) fileTarget("./$normalized") else null)
                ?: return null

            val rootComponents = pathComponents(workspaceRoot.orEmpty()).orEmpty()
            if (!target.path.startsWith("/") && rootComponents.isEmpty()) return null
            val components = absolutePath(target.path, rootComponents) ?: return null
            if (components.isEmpty()) return null
            return "/" + components.joinToString("/")
        }

        fun parse(destination: String, workspaceRoot: String?): FileReference? {
            val rootComponents = pathComponents(workspaceRoot.orEmpty()) ?: return null
            if (rootComponents.isEmpty()) return null

            var normalized = destination.trim()
            if (normalized.startsWith("<") && normalized.endsWith(">") && normalized.length >= 2) {
                normalized = normalized.drop(1).dropLast(1)
            }
            val target = fileTarget(normalized) ?: return null

            val position = splitPosition(target.path, target.fragment)
            val absolute = absolutePath(position.path, rootComponents) ?: return null
            if (absolute.size <= rootComponents.size) return null
            if (!absolute.take(rootComponents.size).toList().equals(rootComponents)) return null

            return FileReference(
                path = absolute.drop(rootComponents.size).joinToString("/"),
                line = position.line,
                column = position.column,
            )
        }

        private data class Target(val path: String, val fragment: String)

        private fun fileTarget(of: String): Target? {
            // OpenAI models write a file they made as `sandbox:/abs/path`: an absolute path.
            if (of.lowercase(Locale.ROOT).startsWith("sandbox:/")) {
                return fileTarget(of.drop("sandbox:".length))
            }
            if (of.lowercase(Locale.ROOT).startsWith("file:")) {
                val uri = runCatching { URI(of) }.getOrNull() ?: return null
                if (!uri.scheme.equals("file", ignoreCase = true)) return null
                val path = uri.path ?: return null
                if (!path.startsWith("/")) return null
                val fragment = uri.rawFragment?.let(::percentDecode) ?: ""
                return Target(path = path, fragment = fragment)
            }

            val acceptedPrefixes = listOf("/", "./", "../", "~/")
            if (acceptedPrefixes.none { of.startsWith(it) }) return null

            var path = of
            var fragment = ""
            val hashIndex = path.indexOf('#')
            if (hashIndex >= 0) {
                fragment = path.substring(hashIndex + 1)
                path = path.substring(0, hashIndex)
            }
            val queryIndex = path.indexOf('?')
            if (queryIndex >= 0) path = path.substring(0, queryIndex)
            return Target(
                path = percentDecode(path),
                fragment = percentDecode(fragment),
            )
        }

        private data class Position(val path: String, val line: Int?, val column: Int?)

        private fun splitPosition(path: String, fragment: String): Position {
            val suffix = Regex(":(\\d+)(?::(\\d+))?$").find(path)
            if (suffix != null) {
                return Position(
                    path = path.substring(0, suffix.range.first),
                    line = positiveInt(suffix.groupValues[1]),
                    column = suffix.groupValues[2].takeIf { it.isNotEmpty() }?.let(::positiveInt),
                )
            }
            val fragmentMatch = Regex("^L(\\d+)(?:C(\\d+))?$", RegexOption.IGNORE_CASE).find(fragment)
            if (fragmentMatch != null) {
                return Position(
                    path = path,
                    line = positiveInt(fragmentMatch.groupValues[1]),
                    column = fragmentMatch.groupValues[2].takeIf { it.isNotEmpty() }?.let(::positiveInt),
                )
            }
            return Position(path = path, line = null, column = null)
        }

        private fun positiveInt(digits: String): Int? {
            val value = digits.toIntOrNull() ?: return null
            return value.takeIf { it > 0 }
        }

        private fun absolutePath(path: String, rootComponents: List<String>): List<String>? {
            if (path.startsWith("/")) return pathComponents(path)
            if (path.startsWith("~/")) {
                if (rootComponents.size < 2 || rootComponents[0] !in listOf("Users", "home")) return null
                return normalize(rootComponents.take(2) + path.drop(2).split('/').filter { it.isNotEmpty() })
            }
            return normalize(rootComponents + path.split('/').filter { it.isNotEmpty() })
        }

        private fun pathComponents(ofAbsolutePath: String): List<String>? {
            val trimmed = ofAbsolutePath.trim()
            if (!trimmed.startsWith("/")) return null
            return normalize(trimmed.split('/').filter { it.isNotEmpty() })
        }

        private fun normalize(components: List<String>): List<String>? {
            val result = ArrayList<String>()
            for (component in components) {
                when (component) {
                    "", "." -> continue
                    ".." -> if (result.isEmpty()) return null else result.removeAt(result.lastIndex)
                    else -> result += component
                }
            }
            return result
        }

        private fun percentDecode(value: String): String {
            if ('%' !in value) return value
            val bytes = java.io.ByteArrayOutputStream()
            var index = 0
            while (index < value.length) {
                val character = value[index]
                if (character == '%' && index + 2 < value.length) {
                    val decoded = value.substring(index + 1, index + 3).toIntOrNull(16)
                    if (decoded != null) {
                        bytes.write(decoded)
                        index += 3
                        continue
                    }
                }
                bytes.write(character.toString().toByteArray(Charsets.UTF_8))
                index += 1
            }
            return bytes.toByteArray().toString(Charsets.UTF_8)
        }
    }
}
