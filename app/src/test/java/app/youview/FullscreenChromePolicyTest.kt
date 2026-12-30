package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Documents the chrome visibility rules used by MainActivity.applyPlayerLayout.
 * Native bottom bar / mini chrome must never stay up during fullscreen.
 */
class FullscreenChromePolicyTest {
    data class Chrome(
        val bottomBar: Boolean,
        val miniChrome: Boolean,
        val playerActions: Boolean,
        val dragHandle: Boolean,
    )

    private fun chromeFor(playerOpen: Boolean, miniPlayer: Boolean, fullscreen: Boolean): Chrome {
        if (!playerOpen) {
            return Chrome(bottomBar = true, miniChrome = false, playerActions = false, dragHandle = false)
        }
        if (fullscreen) {
            return Chrome(bottomBar = false, miniChrome = false, playerActions = false, dragHandle = false)
        }
        if (miniPlayer) {
            return Chrome(bottomBar = true, miniChrome = true, playerActions = false, dragHandle = false)
        }
        return Chrome(bottomBar = true, miniChrome = false, playerActions = true, dragHandle = true)
    }

    @Test
    fun fullscreenHidesAllNativeChrome() {
        val chrome = chromeFor(playerOpen = true, miniPlayer = false, fullscreen = true)
        assertFalse(chrome.bottomBar)
        assertFalse(chrome.miniChrome)
        assertFalse(chrome.playerActions)
        assertFalse(chrome.dragHandle)
    }

    @Test
    fun expandedShowsQueueActionsAndDragHandle() {
        val chrome = chromeFor(playerOpen = true, miniPlayer = false, fullscreen = false)
        assertTrue(chrome.bottomBar)
        assertTrue(chrome.playerActions)
        assertTrue(chrome.dragHandle)
        assertFalse(chrome.miniChrome)
    }

    @Test
    fun miniShowsDockChromeOnly() {
        val chrome = chromeFor(playerOpen = true, miniPlayer = true, fullscreen = false)
        assertTrue(chrome.bottomBar)
        assertTrue(chrome.miniChrome)
        assertFalse(chrome.playerActions)
        assertFalse(chrome.dragHandle)
    }
}
