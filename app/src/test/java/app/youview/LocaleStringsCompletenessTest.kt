package app.youview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Every translated locale must expose the same string and plurals keys as
 * values/strings.xml (English fallback).
 */
class LocaleStringsCompletenessTest {
    @Test
    fun everyLocaleHasAllKeysFromDefault() {
        val res = locateRes()
        val defaultFile = File(res, "values/strings.xml")
        assertTrue(defaultFile.isFile)
        val requiredStrings = parseNames(defaultFile, "string")
        val requiredPlurals = parseNames(defaultFile, "plurals")
        assertTrue("default strings empty", requiredStrings.isNotEmpty())

        val locales = listOf(
            "values-fr",
            "values-es",
            "values-pt-rBR",
            "values-de",
            "values-it",
            "values-ru",
            "values-ar",
            "values-hi",
            "values-zh-rCN",
            "values-ja",
            "values-ko",
            "values-in",
            "values-tr",
        )
        locales.forEach { folder ->
            val file = File(res, "$folder/strings.xml")
            assertTrue("missing $folder/strings.xml", file.isFile)
            val strings = parseNames(file, "string")
            val plurals = parseNames(file, "plurals")
            val missingStrings = requiredStrings - strings
            val missingPlurals = requiredPlurals - plurals
            assertEquals(
                "missing string keys in $folder: $missingStrings",
                emptySet<String>(),
                missingStrings,
            )
            assertEquals(
                "missing plurals keys in $folder: $missingPlurals",
                emptySet<String>(),
                missingPlurals,
            )
            // No unexpected extras that would drift the catalog silently.
            val extraStrings = strings - requiredStrings
            assertEquals(
                "unexpected string keys in $folder: $extraStrings",
                emptySet<String>(),
                extraStrings,
            )
        }

        // LocaleHelper tags match resource folders (English lives in values/).
        LocaleHelper.tagsForTest().forEach { tag ->
            val folder = when (tag) {
                "en" -> "values"
                "pt-BR" -> "values-pt-rBR"
                "zh-CN" -> "values-zh-rCN"
                "id" -> "values-in"
                else -> "values-$tag"
            }
            assertTrue(
                "LocaleHelper tag $tag missing folder $folder",
                File(res, "$folder/strings.xml").isFile,
            )
        }
    }

    @Test
    fun compatI18nCatalogCoversInjectedKeys() {
        val root = locateRepoRoot()
        val catalog = File(root, "compat/i18n.json").readText()
        listOf(
            "queue_add_label",
            "settings_title",
            "settings_entry_fallback",
            "comment_search_hint",
            "reduce_player",
        ).forEach { key ->
            assertTrue("compat/i18n.json missing $key", catalog.contains("\"$key\""))
            LocaleHelper.tagsForTest().forEach { tag ->
                // Rough presence check: each language tag appears under the catalog.
                assertTrue(
                    "compat/i18n.json missing language $tag",
                    catalog.contains("\"$tag\""),
                )
            }
        }
        val bundled = File(root, "app/src/main/assets/extensions/youview-helper/i18n.json")
        // After syncCompat the asset exists; tolerate pre-sync by copying expectation.
        if (bundled.isFile) {
            assertEquals(
                File(root, "compat/i18n.json").readText(),
                bundled.readText(),
            )
        }
    }

    private fun parseNames(file: File, tag: String): Set<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName(tag)
        val names = mutableSetOf<String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as Element
            val name = el.getAttribute("name")
            if (name.isNotBlank()) names += name
        }
        return names
    }

    private fun locateRes(): File = File(locateRepoRoot(), "app/src/main/res")

    private fun locateRepoRoot(): File {
        var dir = File("").absoluteFile
        repeat(8) {
            if (File(dir, "compat/content.js").isFile && File(dir, "app/src/main/res").isDirectory) {
                return dir
            }
            dir = dir.parentFile ?: return@repeat
        }
        error("Could not locate repo root")
    }
}
