package app.youview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Documented defaults must keep historical v39 behaviour.
 */
class YouViewPrefsDefaultsTest {
    @Test
    fun defaultsMatchHistoricalBehaviour() {
        assertTrue(YouViewPrefs.DEFAULTS.tabHomeVisible)
        assertTrue(YouViewPrefs.DEFAULTS.tabShortsVisible)
        assertTrue(YouViewPrefs.DEFAULTS.tabSubscriptionsVisible)
        assertTrue(YouViewPrefs.DEFAULTS.tabQueueVisible)
        assertTrue(YouViewPrefs.DEFAULTS.autoPipOnHome)
        assertTrue(YouViewPrefs.DEFAULTS.autoFullscreenLandscape)
        assertFalse(YouViewPrefs.DEFAULTS.hideShortsShelves)
        assertTrue(YouViewPrefs.DEFAULTS.reversePortrait)
        assertEquals(LocaleHelper.AUTO, YouViewPrefs.DEFAULTS.uiLanguage)
    }
}
