package app.youview

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

/**
 * App UI language. "auto" follows the system; otherwise a BCP-47 tag.
 * When non-auto, the helper uses the same tag for injected web strings;
 * in auto mode injected strings follow the YouTube page language.
 */
object LocaleHelper {
    const val AUTO = "auto"

    /** Tags exposed in settings (must match values-* folders). */
    val SUPPORTED: List<Pair<String, String>> = listOf(
        AUTO to "settings_language_auto",
        "en" to "English",
        "fr" to "Français",
        "es" to "Español",
        "pt-BR" to "Português (Brasil)",
        "de" to "Deutsch",
        "it" to "Italiano",
        "ru" to "Русский",
        "ar" to "العربية",
        "hi" to "हिन्दी",
        "zh-CN" to "简体中文",
        "ja" to "日本語",
        "ko" to "한국어",
        "id" to "Bahasa Indonesia",
        "tr" to "Türkçe",
    )

    fun apply(tag: String) {
        val locales = if (tag.isBlank() || tag == AUTO) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(normalize(tag))
        }
        AppCompatDelegate.setApplicationLocales(locales)
    }

    fun normalize(tag: String): String = when (tag.lowercase()) {
        "zh", "zh-cn", "zh-hans", "zh-hans-cn" -> "zh-CN"
        "pt", "pt-br" -> "pt-BR"
        "in" -> "id"
        else -> tag
    }

    fun label(context: Context, tag: String): String {
        if (tag == AUTO) return context.getString(R.string.settings_language_auto)
        return SUPPORTED.firstOrNull { it.first == tag }?.second ?: tag
    }

    fun tagsForTest(): List<String> =
        SUPPORTED.map { it.first }.filter { it != AUTO }
}
