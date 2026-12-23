package com.uzairansar.hermex.ui.localization

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * Issue #561: the eleven Move-to-Hermes plural strings leaked the iOS substitution reference
 * `%1$#@arg1@` into every `localization_catalog.xml`. Every catalog value must be a clean Android
 * string, and those eleven keys must carry the positional format arguments their call sites fill.
 */
class LocalizationCatalogPlaceholdersTest {

    private val moveToHermesKeys = mapOf(
        "l10n_4a9fc5be50404e17" to 2,
        "l10n_e5d3cd6139a04679" to 2,
        "l10n_1778ccdd8db54461" to 3,
        "l10n_6cd0c9851045aa72" to 2,
        "l10n_aec2530d909af01c" to 2,
        "l10n_c1d5aa766d44b1b8" to 2,
        "l10n_5e252a0c4faa1ea8" to 2,
        "l10n_d753d9f21bee20af" to 2,
        "l10n_993b888e9bad383e" to 2,
        "l10n_71ad5fc49c145f35" to 2,
        "l10n_3718f68701825068" to 2,
    )

    private val catalogFiles: List<File> by lazy {
        val res = listOf(File("src/main/res"), File("app/src/main/res"), File("android/app/src/main/res"))
            .firstOrNull { it.isDirectory }
            ?: throw AssertionError("Cannot find src/main/res from ${File(".").absolutePath}")
        res.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith("values") }
            .map { File(it, "localization_catalog.xml") }
            .filter { it.isFile }
            .sortedBy { it.path }
    }

    @Test
    fun noCatalogValueContainsAnIosSubstitutionPlaceholder() {
        assertTrue("Found only ${catalogFiles.size} localization catalogs", catalogFiles.size >= 19)
        val offenders = catalogFiles.filter { file ->
            val text = file.readText()
            text.contains("#@") || text.contains("%arg")
        }
        assertTrue(
            "iOS substitution placeholders survived in: ${offenders.map { it.parentFile.name }}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun moveToHermesKeysFormatWithTheirArgumentsInEveryLocale() {
        for (file in catalogFiles) {
            val strings = stringValues(file)
            for ((resource, argumentCount) in moveToHermesKeys) {
                val template = strings[resource]
                    ?: throw AssertionError("$resource missing from ${file.parentFile.name}")
                assertFalse("$resource still carries #@ in ${file.parentFile.name}: $template", template.contains("#@"))
                val arguments: Array<Any> = when (argumentCount) {
                    2 -> arrayOf(2, "Laptop")
                    else -> arrayOf(2, "Laptop", "Desktop")
                }
                val rendered = String.format(Locale.US, template, *arguments)
                assertTrue(
                    "$resource in ${file.parentFile.name} leaves a placeholder: $rendered",
                    !rendered.contains("%"),
                )
                assertTrue("$resource in ${file.parentFile.name} lost its count: $rendered", rendered.contains("2"))
                assertTrue("$resource in ${file.parentFile.name} lost its name: $rendered", rendered.contains("Laptop"))
                if (argumentCount == 3) {
                    assertTrue(
                        "$resource in ${file.parentFile.name} lost its third argument: $rendered",
                        rendered.contains("Desktop"),
                    )
                }
            }
        }
    }

    @Test
    fun defaultLocaleKeepsTheIosWordingWithPositionalArguments() {
        val english = stringValues(catalogFiles.first { it.parentFile.name == "values" })
        assertEquals(
            "%1\$d chats on %2\$s are still running. Move once they finish, so no reply is lost.",
            english["l10n_6cd0c9851045aa72"],
        )
        assertEquals("%1\$d chats in %2\$s", english["l10n_4a9fc5be50404e17"])
        assertEquals(
            "%1\$d chats may exist only on %2\$s: %3\$s.",
            english["l10n_1778ccdd8db54461"],
        )
    }

    private fun stringValues(file: File): Map<String, String> {
        val pattern = Regex("<string name=\"(l10n_[0-9a-f]+)\" formatted=\"false\">([^<]*)</string>")
        return pattern.findAll(file.readText()).associate { match ->
            match.groupValues[1] to unescape(match.groupValues[2])
        }
    }

    private fun unescape(raw: String): String {
        val quoted = raw.removePrefix("\"").removeSuffix("\"")
        return quoted
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .replace("\\\"", "\"")
            .replace("\\n", "\n")
            .replace("\\\\", "\\")
    }
}
