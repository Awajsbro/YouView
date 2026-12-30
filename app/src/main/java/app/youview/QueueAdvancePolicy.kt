package app.youview

/**
 * Decides when the native queue must take over from YouTube's own autoplay /
 * up-next navigation. YouTube can change the watch id without a reliable
 * HTML5 `ended` event, so callers combine end signals with this policy.
 */
object QueueAdvancePolicy {
    /**
     * True when YouTube navigated away from our current video after it reached
     * the end (or near-end), and a queued successor exists.
     *
     * Stale helper `videoState` from a previous video must NOT trigger this —
     * [currentReachedEnd] gates that.
     */
    fun shouldForceQueueAdvance(
        incomingVideoId: String?,
        currentVideoId: String?,
        expectedVideoId: String?,
        nextQueuedVideoId: String?,
        currentReachedEnd: Boolean,
    ): Boolean {
        if (!currentReachedEnd) return false
        val incoming = incomingVideoId?.takeIf { it.isNotBlank() } ?: return false
        val next = nextQueuedVideoId?.takeIf { it.isNotBlank() } ?: return false
        if (incoming == expectedVideoId) return false
        if (incoming == next) return false
        if (incoming == currentVideoId) return false
        return true
    }

    /** Near-end threshold used by the helper before YouTube autoplay kicks in. */
    const val NEAR_END_SECONDS = 0.75
}
