package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullscreenExitOrientationPolicyTest {
    @Test
    fun landscapeSensorExitKeepsLandscape() {
        assertFalse(
            FullscreenExitOrientationPolicy.shouldForcePortrait(
                displayLandscape = true,
                holdPortraitFullscreen = false,
            ),
        )
    }

    @Test
    fun uprightExitForcesPortrait() {
        assertTrue(
            FullscreenExitOrientationPolicy.shouldForcePortrait(
                displayLandscape = false,
                holdPortraitFullscreen = false,
            ),
        )
    }

    @Test
    fun manualPortraitStartedFsForcesPortraitEvenIfDisplayLandscape() {
        assertTrue(
            FullscreenExitOrientationPolicy.shouldForcePortrait(
                displayLandscape = true,
                holdPortraitFullscreen = true,
            ),
        )
    }
}
