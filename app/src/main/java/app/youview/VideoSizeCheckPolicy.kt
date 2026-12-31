package app.youview

/**
 * Helper self-check: the video rect must be non-zero, lie inside both the player
 * and the viewport, and not be much smaller than the player (PiP leftover).
 * In PiP, compare against the GeckoView/window viewport after MATCH_PARENT resize —
 * not a leftover landscape FS page rect (e.g. left:92 in a 920-wide layout).
 */
object VideoSizeCheckPolicy {
    const val TOLERANCE_PX = 8
    const val MIN_FILL_RATIO = 0.85
    const val PIP_MIN_AXIS_FILL = 0.92
    const val PIP_MAX_ORIGIN = 16.0

    fun isAcceptable(
        videoLeft: Double,
        videoTop: Double,
        videoWidth: Double,
        videoHeight: Double,
        playerLeft: Double,
        playerTop: Double,
        playerWidth: Double,
        playerHeight: Double,
        viewportWidth: Double,
        viewportHeight: Double,
        uiMode: String = "expanded",
    ): Boolean = detail(
        videoLeft, videoTop, videoWidth, videoHeight,
        playerLeft, playerTop, playerWidth, playerHeight,
        viewportWidth, viewportHeight, uiMode,
    ) == "fit"

    fun detail(
        videoLeft: Double,
        videoTop: Double,
        videoWidth: Double,
        videoHeight: Double,
        playerLeft: Double,
        playerTop: Double,
        playerWidth: Double,
        playerHeight: Double,
        viewportWidth: Double,
        viewportHeight: Double,
        uiMode: String = "expanded",
    ): String {
        if (videoWidth < 2.0 || videoHeight < 2.0) return "video-zero"
        if (playerWidth < 2.0 || playerHeight < 2.0) return "missing-el"
        val vBottom = videoTop + videoHeight
        val vRight = videoLeft + videoWidth
        val pBottom = playerTop + playerHeight
        val pRight = playerLeft + playerWidth
        if (videoTop < playerTop - TOLERANCE_PX ||
            videoLeft < playerLeft - TOLERANCE_PX ||
            vBottom > pBottom + TOLERANCE_PX ||
            vRight > pRight + TOLERANCE_PX
        ) {
            return "outside-player"
        }
        if (videoTop < -TOLERANCE_PX.toDouble() ||
            videoLeft < -TOLERANCE_PX.toDouble() ||
            vBottom > viewportHeight + TOLERANCE_PX ||
            vRight > viewportWidth + TOLERANCE_PX
        ) {
            return "outside-viewport"
        }
        if (uiMode == "pip") {
            // Fixed inset video must own the PiP window; leftover FS offset fails.
            if (videoLeft > PIP_MAX_ORIGIN || videoTop > PIP_MAX_ORIGIN) {
                return "pip-offset"
            }
            if (viewportWidth >= 40.0 && viewportHeight >= 40.0) {
                val fillW = videoWidth / viewportWidth
                val fillH = videoHeight / viewportHeight
                if (fillW < PIP_MIN_AXIS_FILL && fillH < PIP_MIN_AXIS_FILL) {
                    return "undersized"
                }
                if (maxOf(fillW, fillH) < PIP_MIN_AXIS_FILL) {
                    return "undersized"
                }
            }
            return "fit"
        }
        // Letterboxing/pillarboxing fills one axis; reject only when neither does
        // (much smaller leftover after PiP / bad layout).
        if (playerWidth >= 80.0 &&
            videoWidth < playerWidth * MIN_FILL_RATIO &&
            videoHeight < playerHeight * MIN_FILL_RATIO
        ) {
            return "undersized"
        }
        // Shifted player shell (typical post-PiP leftover), not letterboxing inside a
        // full-width player.
        if (viewportWidth >= 80.0 &&
            uiMode != "mini" &&
            playerLeft > 24.0 &&
            playerWidth < viewportWidth * 0.92
        ) {
            return "undersized-viewport"
        }
        return "fit"
    }
}
