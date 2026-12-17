package com.uzairansar.hermex.ui.localization

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Issue #53: every `localizedString("…")` site in the touched screens must resolve to a key in the
 * generated catalogue (`AndroidLocalizationCatalog`). A site whose English text is not a catalogue
 * key silently falls back to English in all 17 non-English locales — the gap measured in
 * `docs/porting/verification-tick-47.md`.
 *
 * Concatenated literals are joined before the lookup, exactly as `localizedString(template, args)`
 * receives them at runtime. Keys that are still missing belong to later #53 slices and are pinned in
 * [knownMissing]; fixing one fails this test until the pin is removed, so the list can only shrink
 * on purpose.
 */
class ComposeLocalizedStringCatalogTest {

    private val touchedFiles = listOf(
        "src/main/java/com/uzairansar/hermex/ui/move/MoveToHermesRoute.kt",
        "src/main/java/com/uzairansar/hermex/ui/settings/SettingsRoute.kt",
        "src/main/java/com/uzairansar/hermex/ui/onboarding/OnboardingRoute.kt",
        "src/main/java/com/uzairansar/hermex/ui/workspace/WorkspaceManagerDialog.kt",
    )

    /** Keys still absent from the catalogue; each one is a later #53 slice. */
    private val knownMissing: Map<String, Set<String>> = mapOf(
        "MoveToHermesRoute.kt" to emptySet(),
        "SettingsRoute.kt" to setOf(
            "On a hardware keyboard. Shift-Return adds a new line.",
            "This Webapp opens chats only on the Profile it serves. Tap to serve every Profile.",
        ),
        "OnboardingRoute.kt" to emptySet(),
        "WorkspaceManagerDialog.kt" to emptySet(),
    )

    /** The ten keys this slice fixed; each must resolve for every locale. */
    private val sliceOneKeys = listOf(
        "This server was removed",
        "Its chats can't be moved because it is no longer configured.",
        "No Hermes server is configured. Add one in Settings, then come back.",
        "Pick the Hermes host that should take %@’s chats.",
        "Copy Missing Chats Again…",
        "%@ was removed from this device, so its remaining chats can’t be copied.",
        "Nothing was changed.",
        "Streamed Text Animation",
        "Message Timestamps",
        "Wrap Lines",
    )

    @Test
    fun sliceOneKeysAreInTheCatalogue() {
        val unresolved = sliceOneKeys.filter { AndroidLocalizationCatalog.resourceId(it) == null }
        assertTrue("Keys from #53 slice 1 missing from the catalogue: $unresolved", unresolved.isEmpty())
    }

    /** The twelve keys #53 slice 2 fixed; each must resolve for every locale. */
    private val sliceTwoKeys = listOf(
        "%@ didn’t answer for them, or two of its Profiles have them. This move won’t copy them.",
        "The record of what was sent can’t be trusted, so nothing more will be sent from it. Scan again to see what %@ still lacks.",
        "This device can’t read the move’s progress right now, which can happen before its storage is unlocked for the first time. Nothing more is sent until it can be read.",
        "Cloudflare Access",
        "Hides the git button, the commit controls, and the file changes recap in chat.",
        "No key configured",
        "No webui server is configured to move.",
        "None reported",
        "Self-hosted",
        "Server URL",
        "Titles, pins and folders move from the webui server to the Hermes host. Nothing is deleted.",
        "Try refreshing the Active Server settings.",
    )

    @Test
    fun sliceTwoKeysAreInTheCatalogue() {
        val unresolved = sliceTwoKeys.filter { AndroidLocalizationCatalog.resourceId(it) == null }
        assertTrue("Keys from #53 slice 2 missing from the catalogue: $unresolved", unresolved.isEmpty())
    }

    /** The nine keys #53 slice 3 fixed; each must resolve for every locale. */
    private val sliceThreeKeys = listOf(
        "Connect to your self-hosted Web UI over Tailscale.",
        "What you get",
        "Your Hermes agent, reachable from Android over Tailscale.",
        "Advanced",
        "Enter the exact HTTPS Tailscale Serve URL your agent returned, for example `https://server.tailnet-name.ts.net`.",
        "Checking server...",
        "Test Connection",
        "Move Up",
        "Move Down",
    )

    @Test
    fun sliceThreeKeysAreInTheCatalogue() {
        val unresolved = sliceThreeKeys.filter { AndroidLocalizationCatalog.resourceId(it) == null }
        assertTrue("Keys from #53 slice 3 missing from the catalogue: $unresolved", unresolved.isEmpty())
    }

    @Test
    fun everyLocalizedStringLiteralInTouchedFilesResolves() {
        val literalExpression = Regex(
            "localizedString\\(\\s*(\"(?:[^\"\\\\]|\\\\.)*\"(?:\\s*\\+\\s*\"(?:[^\"\\\\]|\\\\.)*\")*)",
        )
        val literalPart = Regex("\"(?:[^\"\\\\]|\\\\.)*\"")
        var sites = 0
        val missing = linkedMapOf<String, MutableSet<String>>()

        for (path in touchedFiles) {
            val file = sourceFile(path)
            val text = file.readText()
            val unresolved = mutableSetOf<String>()
            for (match in literalExpression.findAll(text)) {
                sites++
                val key = literalPart.findAll(match.groupValues[1]).joinToString("") { unescape(it.value) }
                if (AndroidLocalizationCatalog.resourceId(key) == null) unresolved.add(key)
            }
            missing[file.name] = unresolved
        }

        assertTrue("Parsed only $sites localizedString sites; the source scan is broken", sites >= 200)
        assertEquals(
            "Unresolved localizedString keys changed; fix the key or update the #53 pin",
            knownMissing,
            missing,
        )
    }

    private fun sourceFile(path: String): File {
        val candidates = listOf(File(path), File("app", path), File("android/app", path))
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("Cannot find $path from ${File(".").absolutePath}")
    }

    private fun unescape(literal: String): String {
        val body = literal.substring(1, literal.length - 1)
        val out = StringBuilder()
        var index = 0
        while (index < body.length) {
            val character = body[index]
            if (character == '\\' && index + 1 < body.length) {
                when (val escaped = body[index + 1]) {
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    'r' -> out.append('\r')
                    else -> out.append(escaped)
                }
                index += 2
            } else {
                out.append(character)
                index++
            }
        }
        return out.toString()
    }
}
