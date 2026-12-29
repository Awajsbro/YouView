package app.youview

/**
 * Landscape while a video is open enters fullscreen; portrait leaves it.
 * Reverse portrait is treated as portrait.
 */
object OrientationPolicy {
    fun shouldEnterFullscreen(isLandscape: Boolean, playerOpen: Boolean): Boolean =
        isLandscape && playerOpen

    fun shouldExitFullscreen(isLandscape: Boolean, fullscreen: Boolean): Boolean =
        !isLandscape && fullscreen
}
