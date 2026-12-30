package app.youview

/**
 * Landscape while a video is open (expanded) enters fullscreen.
 *
 * Sensor-driven fullscreen (entered already in landscape) exits when the device
 * returns to portrait. Button-driven fullscreen from portrait keeps a landscape
 * lock ([holdPortraitFullscreen]) so orientation policy must not bounce it out —
 * only YouTube's exit / Back leaves that mode.
 */
object OrientationPolicy {
    fun shouldEnterFullscreen(isLandscape: Boolean, playerOpenExpanded: Boolean): Boolean =
        isLandscape && playerOpenExpanded

    fun shouldExitFullscreen(
        isLandscape: Boolean,
        fullscreen: Boolean,
        holdPortraitFullscreen: Boolean,
    ): Boolean {
        if (!fullscreen || isLandscape) return false
        // Button/forced-landscape path: stay until user/YT exits.
        if (holdPortraitFullscreen) return false
        // Sensor path: portrait means leave immersive.
        return true
    }
}
