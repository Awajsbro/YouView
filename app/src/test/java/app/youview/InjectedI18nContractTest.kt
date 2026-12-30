package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Injected helper strings must honor prefs.uiLanguage when set, and fall back
 * to the YouTube page language only in auto mode.
 */
class InjectedI18nContractTest {
    @Test
    fun contentJsHonorsUiLanguagePref() {
        val js = readCompat("content.js")
        assertTrue(js.contains("function injectLangTag"))
        assertTrue(js.contains("helperPrefs.uiLanguage"))
        assertTrue(js.contains("refreshInjectedLabels"))
        assertTrue(
            "t() must use injectLangTag, not page language alone",
            js.contains("const lang = injectLangTag()"),
        )
        assertTrue(js.contains("uiLanguage: (message && message.uiLanguage) || \"auto\""))
    }

    @Test
    fun commentSearchStaysInsidePanel() {
        val js = readCompat("content.js")
        assertTrue(js.contains("function commentsPanelEl"))
        assertTrue(js.contains("placeCommentSearch"))
        assertTrue(js.contains("foldText"))
        assertTrue(js.contains("type: \"commentFilter\""))
        assertFalse(
            "must not click generic ytm-button-renderer for load-more",
            js.contains("ytm-button-renderer button"),
        )
    }

    private fun readCompat(name: String): String {
        var dir = File("").absoluteFile
        repeat(8) {
            val candidate = File(dir, "compat/$name")
            if (candidate.isFile) return candidate.readText()
            dir = dir.parentFile ?: return@repeat
        }
        throw AssertionError("Could not locate compat/$name")
    }
}
