package app.youview

/**
 * Helper self-check: the video rect must be non-zero and lie inside both the
 * player and the viewport (a top:-414 video must fail).
 */
object VideoSizeCheckPolicy {
    const val TOLERANCE_PX = 8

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
    ): Boolean = detail(
        videoLeft, videoTop, videoWidth, videoHeight,
        playerLeft, playerTop, playerWidth, playerHeight,
        viewportWidth, viewportHeight,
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
        return "fit"
    }
}
