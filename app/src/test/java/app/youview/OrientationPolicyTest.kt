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
    fun sensorPortraitExitsFullscreen() {
        assertTrue(
            OrientationPolicy.shouldExitFullscreen(
                isLandscape = false,
                fullscreen = true,
                holdPortraitFullscreen = false,
            ),
        )
    }

    @Test
    fun buttonPortraitFullscreenDoesNotExitViaOrientation() {
        assertFalse(
            OrientationPolicy.shouldExitFullscreen(
                isLandscape = false,
                fullscreen = true,
                holdPortraitFullscreen = true,
            ),
        )
    }

    @Test
    fun landscapeNeverExitsViaOrientationPolicy() {
        assertFalse(
            OrientationPolicy.shouldExitFullscreen(
                isLandscape = true,
                fullscreen = true,
                holdPortraitFullscreen = false,
            ),
        )
        assertFalse(
            OrientationPolicy.shouldExitFullscreen(
                isLandscape = true,
                fullscreen = true,
                holdPortraitFullscreen = true,
            ),
        )
    }
}
