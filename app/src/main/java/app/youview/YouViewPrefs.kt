package app.youview

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * Persistent youView settings. Defaults match historical v39 behaviour.
 */
class YouViewPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var tabHomeVisible: Boolean
        get() = prefs.getBoolean(KEY_TAB_HOME, true)
        set(value) = prefs.edit().putBoolean(KEY_TAB_HOME, value).apply()

    var tabShortsVisible: Boolean
        get() = prefs.getBoolean(KEY_TAB_SHORTS, true)
        set(value) = prefs.edit().putBoolean(KEY_TAB_SHORTS, value).apply()

    var tabSubscriptionsVisible: Boolean
        get() = prefs.getBoolean(KEY_TAB_SUBSCRIPTIONS, true)
        set(value) = prefs.edit().putBoolean(KEY_TAB_SUBSCRIPTIONS, value).apply()

    var tabQueueVisible: Boolean
        get() = prefs.getBoolean(KEY_TAB_QUEUE, true)
        set(value) = prefs.edit().putBoolean(KEY_TAB_QUEUE, value).apply()

    /** Automatic picture-in-picture when leaving the app while a video plays. */
    var autoPipOnHome: Boolean
        get() = prefs.getBoolean(KEY_AUTO_PIP, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_PIP, value).apply()

    /** Enter immersive fullscreen when rotating to landscape on an open player. */
    var autoFullscreenLandscape: Boolean
        get() = prefs.getBoolean(KEY_AUTO_FS, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_FS, value).apply()

    /** Hide Shorts shelves / carousels in the home feed. */
    var hideShortsShelves: Boolean
        get() = prefs.getBoolean(KEY_HIDE_SHORTS, false)
        set(value) = prefs.edit().putBoolean(KEY_HIDE_SHORTS, value).apply()

    /** Allow reverse (upside-down) portrait via FULL_SENSOR. */
    var reversePortrait: Boolean
        get() = prefs.getBoolean(KEY_REVERSE_PORTRAIT, true)
        set(value) = prefs.edit().putBoolean(KEY_REVERSE_PORTRAIT, value).apply()

    /**
     * Native UI language: [LocaleHelper.AUTO] follows the system, otherwise a
     * BCP-47 tag such as "fr" or "pt-BR".
     */
    var uiLanguage: String
        get() = prefs.getString(KEY_UI_LANGUAGE, LocaleHelper.AUTO) ?: LocaleHelper.AUTO
        set(value) = prefs.edit().putString(KEY_UI_LANGUAGE, value).apply()

    fun toHelperPayload(): JSONObject =
        JSONObject()
            .put("type", "prefs")
            .put("hideShortsShelves", hideShortsShelves)
            .put("autoPipOnHome", autoPipOnHome)
            .put("autoFullscreenLandscape", autoFullscreenLandscape)
            .put("reversePortrait", reversePortrait)
            .put("tabHomeVisible", tabHomeVisible)
            .put("tabShortsVisible", tabShortsVisible)
            .put("tabSubscriptionsVisible", tabSubscriptionsVisible)
            .put("tabQueueVisible", tabQueueVisible)
            .put("uiLanguage", uiLanguage)

    companion object {
        const val PREFS_NAME = "youview_prefs"
        const val KEY_TAB_HOME = "tab_home"
        const val KEY_TAB_SHORTS = "tab_shorts"
        const val KEY_TAB_SUBSCRIPTIONS = "tab_subscriptions"
        const val KEY_TAB_QUEUE = "tab_queue"
        const val KEY_AUTO_PIP = "auto_pip"
        const val KEY_AUTO_FS = "auto_fs_landscape"
        const val KEY_HIDE_SHORTS = "hide_shorts_shelves"
        const val KEY_REVERSE_PORTRAIT = "reverse_portrait"
        const val KEY_UI_LANGUAGE = "ui_language"

        /** Historical v39 defaults (also used by unit tests). */
        data class Defaults(
            val tabHomeVisible: Boolean = true,
            val tabShortsVisible: Boolean = true,
            val tabSubscriptionsVisible: Boolean = true,
            val tabQueueVisible: Boolean = true,
            val autoPipOnHome: Boolean = true,
            val autoFullscreenLandscape: Boolean = true,
            val hideShortsShelves: Boolean = false,
            val reversePortrait: Boolean = true,
            val uiLanguage: String = LocaleHelper.AUTO,
        )

        val DEFAULTS = Defaults()
    }
}
