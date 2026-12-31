package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeFullscreenPolicyTest {
    @Test
    fun playerContainerOrExitIconCountsAsReal() {
        assertTrue(
            YoutubeFullscreenPolicy.isRealMobileFullscreen(
                fullscreenElementId = "player-container-id",
                exitIconVisible = false,
            ),
        )
        assertTrue(
            YoutubeFullscreenPolicy.isRealMobileFullscreen(
                fullscreenElementId = null,
                exitIconVisible = true,
            ),
        )
    }

    @Test
    fun moviePlayerAloneIsNotReal() {
        assertFalse(
            YoutubeFullscreenPolicy.isRealMobileFullscreen(
                fullscreenElementId = "movie_player",
                exitIconVisible = false,
            ),
        )
        assertTrue(YoutubeFullscreenPolicy.isBarePlayerApiFullscreen("movie_player"))
    }
}
