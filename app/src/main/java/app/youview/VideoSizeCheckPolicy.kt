package app.youview

/**
 * Helper self-check: the video rect must be non-zero and fit inside the player.
 * Used by unit tests and mirrored in the page helper's videoSizeCheck payload.
 */
object VideoSizeCheckPolicy {
    const val TOLERANCE_PX = 8

    fun isAcceptable(
        videoWidth: Double,
        videoHeight: Double,
        playerWidth: Double,
        playerHeight: Double,
    ): Boolean {
        if (videoWidth < 2.0 || videoHeight < 2.0) return false
        if (playerWidth < 2.0 || playerHeight < 2.0) return false
        if (videoHeight > playerHeight + TOLERANCE_PX) return false
        if (videoWidth > playerWidth + TOLERANCE_PX) return false
        return true
    }

    fun detail(
        videoWidth: Double,
        videoHeight: Double,
        playerWidth: Double,
        playerHeight: Double,
    ): String {
        if (videoWidth < 2.0 || videoHeight < 2.0) return "video-zero"
        if (playerWidth < 2.0 || playerHeight < 2.0) return "missing-el"
        if (videoHeight > playerHeight + TOLERANCE_PX ||
            videoWidth > playerWidth + TOLERANCE_PX
        ) {
            return "video-overflow"
        }
        return "fit"
    }
}
