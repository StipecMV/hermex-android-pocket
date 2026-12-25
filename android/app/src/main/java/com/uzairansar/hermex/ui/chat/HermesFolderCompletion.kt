package com.uzairansar.hermex.ui.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The workspace picker's folder suggestions on a Hermes host (#651, iOS `HermesFolderCompletion`,
 * `HermesProjects.swift:33-87`): a typed absolute folder (`/…` or `~/…`) asks the host's
 * `complete.path` for its folders and keeps the typed prefix, and an open or filtered picker
 * offers the chat's own folder and the Profile's project folders.
 */
object HermesFolderCompletion {

    /** Whether the typed prefix is an absolute folder the host's `complete.path` answers. */
    fun completes(word: String): Boolean {
        val typed = word.trim()
        return (typed.startsWith("/") || typed.startsWith("~/")) && !typed.contains('\n')
    }

    /**
     * The folder rows one `complete.path` reply carries for [word] (iOS
     * `HermesFolderCompletion.suggestions(from:typed:)`): only `meta == "dir"` rows, a trailing
     * `/` kept, hidden entries offered only when the typed name starts with `.`, and the typed
     * prefix kept in front (`parent + name + "/"`).
     */
    fun suggestions(reply: JsonObject, word: String): List<String> {
        val typed = word.trim()
        val slash = typed.lastIndexOf('/')
        if (slash < 0) return emptyList()
        val parent = typed.substring(0, slash + 1)
        val showsHidden = typed.substring(slash + 1).startsWith(".")
        val items = reply["items"] as? JsonArray ?: return emptyList()
        return items.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            if (item.text("meta") != "dir") return@mapNotNull null
            var name = item.text("display") ?: item.text("text") ?: return@mapNotNull null
            while (name.endsWith("/")) name = name.dropLast(1)
            if (name.isEmpty() || name.contains('/') || (!showsHidden && name.startsWith("."))) {
                return@mapNotNull null
            }
            parent + name + "/"
        }
    }

    /**
     * The picker's default choices: the chat's current folder first, then the Profile's project
     * folders (iOS `HermesFolderCompletion.choices(current:projects:sessions:profile:)`, with the
     * project folders the `projects.tree` read already hands the composer as its roots). The list
     * is de-duplicated and blank folders are dropped.
     */
    fun choices(current: String?, roots: List<String?>): List<String> {
        val seen = mutableSetOf<String>()
        val out = mutableListOf<String>()
        for (candidate in listOf(current) + roots) {
            val folder = candidate?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            if (seen.add(folder)) out += folder
        }
        return out
    }

    private fun JsonObject.text(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
}
