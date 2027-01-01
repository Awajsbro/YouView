package app.youview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSizeCheckPolicyTest {
    @Test
    fun rejectsZeroHeightVideo() {
        assertFalse(
            VideoSizeCheckPolicy.isAcceptable(
                videoLeft = 0.0, videoTop = 0.0, videoWidth = 920.0, videoHeight = 0.0,
                playerLeft = 0.0, playerTop = 0.0, playerWidth = 920.0, playerHeight = 414.0,
                viewportWidth = 920.0, viewportHeight = 414.0,
            ),
        )
        assertEquals(
            "video-zero",
            VideoSizeCheckPolicy.detail(
                0.0, 0.0, 920.0, 0.0,
                0.0, 0.0, 920.0, 414.0,
                920.0, 414.0,
            ),
        )
    }

    @Test
    fun rejectsNegativeTopOutsidePlayer() {
        assertEquals(
            "outside-player",
            VideoSizeCheckPolicy.detail(
                videoLeft = 0.0, videoTop = -414.0, videoWidth = 920.0, videoHeight = 414.0,
                playerLeft = 0.0, playerTop = 0.0, playerWidth = 920.0, playerHeight = 414.0,
                viewportWidth = 920.0, viewportHeight = 414.0,
            ),
        )
    }

    @Test
    fun rejectsVideoMuchSmallerThanPlayer() {
        assertEquals(
            "undersized",
            VideoSizeCheckPolicy.detail(
                videoLeft = 40.0, videoTop = 80.0, videoWidth = 250.0, videoHeight = 140.0,
                playerLeft = 0.0, playerTop = 48.0, playerWidth = 414.0, playerHeight = 233.0,
                viewportWidth = 414.0, viewportHeight = 763.0,
            ),
        )
    }

    @Test
    fun rejectsShiftedUndersizedViewportAfterPip() {
        assertEquals(
            "undersized-viewport",
            VideoSizeCheckPolicy.detail(
                videoLeft = 52.0, videoTop = 48.0, videoWidth = 362.0, videoHeight = 204.0,
                playerLeft = 52.0, playerTop = 48.0, playerWidth = 362.0, playerHeight = 204.0,
                viewportWidth = 414.0, viewportHeight = 763.0,
            ),
        )
    }

    @Test
    fun acceptsLetterboxedFit() {
        assertTrue(
            VideoSizeCheckPolicy.isAcceptable(
                videoLeft = 92.0, videoTop = 0.0, videoWidth = 736.0, videoHeight = 414.0,
                playerLeft = 0.0, playerTop = 0.0, playerWidth = 920.0, playerHeight = 414.0,
                viewportWidth = 920.0, viewportHeight = 414.0,
            ),
        )
        assertEquals(
            "fit",
            VideoSizeCheckPolicy.detail(
                92.0, 0.0, 736.0, 414.0,
                0.0, 0.0, 920.0, 414.0,
                920.0, 414.0,
            ),
        )
    }

    @Test
    fun pipRejectsOffsetVideoInsidePipWindow() {
        assertEquals(
            "pip-offset",
            VideoSizeCheckPolicy.detail(
                videoLeft = 40.0, videoTop = 0.0, videoWidth = 180.0, videoHeight = 129.0,
                playerLeft = 0.0, playerTop = 0.0, playerWidth = 229.0, playerHeight = 129.0,
                viewportWidth = 229.0, viewportHeight = 129.0,
                uiMode = "pip",
            ),
        )
    }

    @Test
    fun pipAcceptsFixedInsetFill() {
        assertEquals(
            "fit",
            VideoSizeCheckPolicy.detail(
                videoLeft = 0.0, videoTop = 0.0, videoWidth = 229.0, videoHeight = 129.0,
                playerLeft = 0.0, playerTop = 0.0, playerWidth = 229.0, playerHeight = 129.0,
                viewportWidth = 229.0, viewportHeight = 129.0,
                uiMode = "pip",
            ),
        )
    }

    @Test
    fun pipCssMatchesGeckoWhenCssEqualsViewOverDpr() {
        assertTrue(
            VideoSizeCheckPolicy.cssViewportMatchesGecko(
                innerWidth = 229.0,
                innerHeight = 129.0,
                geckoWidthPx = 600,
                geckoHeightPx = 338,
                devicePixelRatio = 2.62,
                visualViewportW = 229.0,
                visualViewportH = 129.0,
            ),
        )
    }

    @Test
    fun pipCssRejectsLeftoverLandscapeViewportVsGeckoPipSize() {
        // CSS still looks like landscape FS while GeckoView is already PiP-sized.
        assertFalse(
            VideoSizeCheckPolicy.cssViewportMatchesGecko(
                innerWidth = 2400.0,
                innerHeight = 1080.0,
                geckoWidthPx = 600,
                geckoHeightPx = 338,
                devicePixelRatio = 1.0,
            ),
        )
        assertFalse(
            VideoSizeCheckPolicy.cssViewportMatchesGecko(
                innerWidth = 914.0,
                innerHeight = 411.0,
                geckoWidthPx = 600,
                geckoHeightPx = 338,
                devicePixelRatio = 2.62,
            ),
        )
    }

    @Test
    fun pipCssAcceptsDprOneWhenInnerMatchesGeckoPixels() {
        assertTrue(
            VideoSizeCheckPolicy.cssViewportMatchesGecko(
                innerWidth = 400.0,
                innerHeight = 225.0,
                geckoWidthPx = 400,
                geckoHeightPx = 225,
                devicePixelRatio = 1.0,
            ),
        )
    }

    @Test
    fun surfaceBoundsRejectStaleLandscapeVsPipView() {
        assertFalse(
            VideoSizeCheckPolicy.surfaceBoundsMatchView(
                surfaceWidth = 2400,
                surfaceHeight = 1080,
                viewWidth = 598,
                viewHeight = 336,
            ),
        )
        assertTrue(
            VideoSizeCheckPolicy.surfaceBoundsMatchView(
                surfaceWidth = 598,
                surfaceHeight = 336,
                viewWidth = 598,
                viewHeight = 336,
            ),
        )
    }

    @Test
    fun strictCssRejectsNavBarTallShortfallThatLooseMatchAllows() {
        // Loose PiP match uses ~20% tolerance; FS confirm must not.
        assertTrue(
            VideoSizeCheckPolicy.cssViewportMatchesGecko(
                innerWidth = 2400.0,
                innerHeight = 1000.0,
                geckoWidthPx = 2400,
                geckoHeightPx = 1080,
                devicePixelRatio = 1.0,
            ),
        )
        assertFalse(
            VideoSizeCheckPolicy.cssViewportMatchesGeckoStrict(
                innerWidth = 2400.0,
                innerHeight = 1000.0,
                geckoWidthPx = 2400,
                geckoHeightPx = 1080,
                devicePixelRatio = 1.0,
            ),
        )
        assertTrue(
            VideoSizeCheckPolicy.cssViewportMatchesGeckoStrict(
                innerWidth = 2400.0,
                innerHeight = 1080.0,
                geckoWidthPx = 2400,
                geckoHeightPx = 1080,
                devicePixelRatio = 1.0,
            ),
        )
    }

    @Test
    fun contentBottomMustReachInnerHeight() {
        assertFalse(
            VideoSizeCheckPolicy.contentReachesViewportBottom(
                videoTop = 0.0,
                videoHeight = 980.0,
                playerTop = 0.0,
                playerHeight = 980.0,
                innerHeight = 1080.0,
            ),
        )
        assertTrue(
            VideoSizeCheckPolicy.contentReachesViewportBottom(
                videoTop = 0.0,
                videoHeight = 1075.0,
                playerTop = 0.0,
                playerHeight = 1080.0,
                innerHeight = 1080.0,
            ),
        )
    }
}
