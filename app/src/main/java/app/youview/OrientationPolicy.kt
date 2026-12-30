package app.youview

/**
 * Landscape while a video is open (expanded) enters fullscreen; portrait leaves it
 * once fullscreen has observed landscape (or immediately for sensor-driven FS).
 * Reverse portrait is treated as portrait.
 *
 * Manual YouTube-fullscreen while still in portrait may hold until the device
 * has been landscape once, so the forced rotation does not bounce straight out.
 */
object OrientationPolicy {
    fun shouldEnterFullscreen(isLandscape: Boolean, playerOpenExpanded: Boolean): Boolean =
        isLandscape && playerOpenExpanded

    fun shouldExitFullscreen(
        isLandscape: Boolean,
        fullscreen: Boolean,
        reachedLandscape: Boolean,
        holdPortraitFullscreen: Boolean,
    ): Boolean {
        if (!fullscreen || isLandscape) return false
        if (holdPortraitFullscreen && !reachedLandscape) return false
        return true
    }
}
