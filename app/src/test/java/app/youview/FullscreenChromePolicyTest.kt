package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Documents the chrome visibility rules used by MainActivity.applyPlayerLayout.
 * Native bottom bar / mini chrome / drag handle must never stay up during fullscreen.
 * The redundant File/Commentaires action bar is removed.
 */
class FullscreenChromePolicyTest {
    data class Chrome(
        val bottomBar: Boolean,
        val miniChrome: Boolean,
        val dragHandle: Boolean,
        val queueOnTop: Boolean,
    )

    private fun chromeFor(
        playerOpen: Boolean,
        miniPlayer: Boolean,
        fullscreen: Boolean,
        queueVisible: Boolean,
    ): Chrome {
        if (!playerOpen) {
            return Chrome(bottomBar = true, miniChrome = false, dragHandle = false, queueOnTop = queueVisible)
        }
        if (fullscreen) {
            return Chrome(bottomBar = false, miniChrome = false, dragHandle = false, queueOnTop = false)
        }
        if (miniPlayer) {
            return Chrome(bottomBar = true, miniChrome = true, dragHandle = false, queueOnTop = queueVisible)
        }
        return Chrome(bottomBar = true, miniChrome = false, dragHandle = true, queueOnTop = queueVisible)
    }

    @Test
    fun fullscreenHidesAllNativeChrome() {
        val chrome = chromeFor(playerOpen = true, miniPlayer = false, fullscreen = true, queueVisible = false)
        assertFalse(chrome.bottomBar)
        assertFalse(chrome.miniChrome)
        assertFalse(chrome.dragHandle)
        assertFalse(chrome.queueOnTop)
    }

    @Test
    fun expandedShowsDragHandleNotMini() {
        val chrome = chromeFor(playerOpen = true, miniPlayer = false, fullscreen = false, queueVisible = false)
        assertTrue(chrome.bottomBar)
        assertTrue(chrome.dragHandle)
        assertFalse(chrome.miniChrome)
    }

    @Test
    fun miniShowsDockChromeOnly() {
        val chrome = chromeFor(playerOpen = true, miniPlayer = true, fullscreen = false, queueVisible = false)
        assertTrue(chrome.bottomBar)
        assertTrue(chrome.miniChrome)
        assertFalse(chrome.dragHandle)
    }

    @Test
    fun queuePanelCanSitAboveExpandedPlayer() {
        val chrome = chromeFor(playerOpen = true, miniPlayer = false, fullscreen = false, queueVisible = true)
        assertTrue(chrome.queueOnTop)
    }
}
