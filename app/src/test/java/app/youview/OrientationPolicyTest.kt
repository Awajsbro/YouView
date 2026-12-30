package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrientationPolicyTest {
    @Test
    fun landscapeOpensFullscreenOnlyWhenPlayerIsExpanded() {
        assertTrue(OrientationPolicy.shouldEnterFullscreen(true, true))
        assertFalse(OrientationPolicy.shouldEnterFullscreen(true, false))
        assertFalse(OrientationPolicy.shouldEnterFullscreen(false, true))
    }

    @Test
    fun portraitLeavesFullscreenAfterLandscapeWasSeen() {
        assertTrue(
            OrientationPolicy.shouldExitFullscreen(
                isLandscape = false,
                fullscreen = true,
                reachedLandscape = true,
                holdPortraitFullscreen = false,
            ),
        )
        assertTrue(
            OrientationPolicy.shouldExitFullscreen(
                isLandscape = false,
                fullscreen = true,
                reachedLandscape = true,
                holdPortraitFullscreen = true,
            ),
        )
    }

    @Test
    fun portraitHoldKeepsManualFullscreenUntilLandscape() {
        assertFalse(
            OrientationPolicy.shouldExitFullscreen(
                isLandscape = false,
                fullscreen = true,
                reachedLandscape = false,
                holdPortraitFullscreen = true,
            ),
        )
        assertTrue(
            OrientationPolicy.shouldExitFullscreen(
                isLandscape = false,
                fullscreen = true,
                reachedLandscape = false,
                holdPortraitFullscreen = false,
            ),
        )
    }

    @Test
    fun landscapeNeverExitsViaOrientationPolicy() {
        assertFalse(
            OrientationPolicy.shouldExitFullscreen(
                isLandscape = true,
                fullscreen = true,
                reachedLandscape = true,
                holdPortraitFullscreen = false,
            ),
        )
    }
}
