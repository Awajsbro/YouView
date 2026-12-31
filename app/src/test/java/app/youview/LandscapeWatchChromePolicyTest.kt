package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Landscape expanded watch must not keep the bottom tab bar — it clips the
 * YouTube player (video taller than the remaining viewport).
 */
class LandscapeWatchChromePolicyTest {
    private fun showBottomBar(
        playerOpen: Boolean,
        miniPlayer: Boolean,
        fullscreen: Boolean,
        landscape: Boolean,
    ): Boolean {
        if (!playerOpen) return true
        if (fullscreen) return false
        if (miniPlayer) return true
        // Expanded watch in landscape: hide tabs so the player fills the viewport.
        if (landscape) return false
        return true
    }

    @Test
    fun landscapeExpandedHidesTabs() {
        assertFalse(
            showBottomBar(
                playerOpen = true,
                miniPlayer = false,
                fullscreen = false,
                landscape = true,
            ),
        )
    }

    @Test
    fun portraitExpandedShowsTabs() {
        assertTrue(
            showBottomBar(
                playerOpen = true,
                miniPlayer = false,
                fullscreen = false,
                landscape = false,
            ),
        )
    }

    @Test
    fun miniAlwaysShowsTabs() {
        assertTrue(
            showBottomBar(
                playerOpen = true,
                miniPlayer = true,
                fullscreen = false,
                landscape = true,
            ),
        )
    }
}
