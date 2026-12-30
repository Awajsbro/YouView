package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrientationPolicyTest {
    @Test
    fun landscapeOpensFullscreenOnlyWhenPlayerIsOpen() {
        assertTrue(OrientationPolicy.shouldEnterFullscreen(true, true))
        assertFalse(OrientationPolicy.shouldEnterFullscreen(true, false))
        assertTrue(OrientationPolicy.shouldExitFullscreen(false, true))
        assertFalse(OrientationPolicy.shouldExitFullscreen(true, true))
    }

    @Test
    fun portraitAndReversePortraitLeaveFullscreen() {
        // Reverse portrait is reported as ORIENTATION_PORTRAIT by Android.
        assertTrue(OrientationPolicy.shouldExitFullscreen(isLandscape = false, fullscreen = true))
        assertFalse(OrientationPolicy.shouldEnterFullscreen(isLandscape = false, playerOpen = true))
    }
}
