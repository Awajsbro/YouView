package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards page-observable product branding in the helper content script / CSS.
 * YouTube page scripts must not see "youview" in DOM ids, classes, data attrs,
 * CSS selectors, window globals (except the healthcheck harness gate), custom
 * events, storage keys, or console logs. MAIN-world page-bridge injection is gone.
 */
class PageStealthContractTest {
    @Test
    fun contentCssHasNoYouviewTokens() {
        val css = readCompat("content.css")
        assertFalse(
            "content.css must not contain youview tokens",
            css.contains("youview", ignoreCase = true),
        )
    }

    @Test
    fun contentJsAvoidsPageVisibleYouviewTraces() {
        val js = readCompat("content.js")
        val forbidden = listOf(
            "__youviewHelper",
            "__youviewPageBridge",
            "__youview_req",
            "__youview_res",
            "__youview_log",
            "__YOUVIEW_SELECTORS__",
            "__YOUVIEW_I18N__",
            "data-youview-bridge",
            "__youviewHooked",
            "youview-menu-",
            "youview-comment-search",
            "youview-pull-handle",
            "youview-library-settings",
            "youview-mini",
            "youview-pip",
            "youview-fullscreen",
            "youview-hide-shorts",
            "youviewScroll",
            "youviewArmPlay",
            "console.warn(\"youView",
            "console.log(\"youView",
            "console.warn('youView",
            "console.log('youView",
        )
        forbidden.forEach { token ->
            assertFalse(
                "content.js must not contain page-visible token: $token",
                js.contains(token),
            )
        }
        // Neutral DOM surface used instead.
        assertTrue(js.contains("\"aq-entry\"") || js.contains("'aq-entry'"))
        assertTrue(js.contains("\"as-entry\"") || js.contains("'as-entry'"))
        assertTrue(js.contains("mode-mini"))
        assertTrue(js.contains("hide-shorts-rails"))
        assertTrue(js.contains("attachShadow({ mode: \"closed\" })"))
        assertTrue(js.contains("wrappedJSObject"))
        assertTrue(js.contains("WeakSet"))
        assertFalse(
            "library settings pill must not be injected into the page",
            js.contains("btn.id = \"ls-entry\"") || js.contains("btn.id = 'ls-entry'"),
        )
        assertTrue("content script must request prefs after load", js.contains("helperReady"))
        assertTrue(js.contains("uiLanguage"))
    }

    @Test
    fun youviewCompatOnlyUnderHarness() {
        val js = readCompat("content.js")
        assertTrue(
            "healthcheck harness flag must gate the probe",
            js.contains("window.__helperHarness"),
        )
        assertTrue(
            "compat probe assignment must be harness-gated",
            js.contains("if (harness)") && js.contains("window.__youviewCompat = compatApi"),
        )
    }

    @Test
    fun noMainWorldPageBridge() {
        val manifest = readCompat("manifest.json")
        assertFalse(
            "MAIN-world page-bridge content script must be removed",
            manifest.contains("page-bridge.js"),
        )
        assertFalse(manifest.contains("\"world\": \"MAIN\""))
        val bridge = File(compatRoot(), "page-bridge.js")
        assertFalse(
            "compat/page-bridge.js must be deleted",
            bridge.exists(),
        )
        val bundled = File(assetsHelper(), "page-bridge.js")
        // Bundled copy is refreshed by syncCompat on build; source tree must not keep it.
        if (bundled.exists()) {
            // Allow stale asset until next syncCompat; source of truth is compat/.
        }
        assertFalse(
            "web_accessible_resources must not expose page-bridge.js",
            manifest.contains("page-bridge"),
        )
    }

    @Test
    fun webI18nSettingsEntryIsNeutral() {
        val i18n = readCompat("i18n.json")
        assertFalse(
            "page-injected settings label must not include the product brand",
            Regex(
                "\"settings_entry_fallback\"\\s*:\\s*\\{[^}]*youview",
                RegexOption.IGNORE_CASE,
            ).containsMatchIn(i18n),
        )
        assertTrue(i18n.contains("App settings") || i18n.contains("Réglages de l'app"))
    }

    private fun readCompat(name: String): String = File(compatRoot(), name).readText()

    private fun compatRoot(): File {
        var dir = File("").absoluteFile
        repeat(8) {
            val candidate = File(dir, "compat")
            if (candidate.isDirectory) return candidate
            dir = dir.parentFile ?: return@repeat
        }
        throw AssertionError("Could not locate compat/")
    }

    private fun assetsHelper(): File {
        var dir = File("").absoluteFile
        repeat(8) {
            val candidate = File(dir, "app/src/main/assets/extensions/youview-helper")
            if (candidate.isDirectory) return candidate
            dir = dir.parentFile ?: return@repeat
        }
        return File("src/main/assets/extensions/youview-helper")
    }
}
