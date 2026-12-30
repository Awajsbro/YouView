package app.youview

/**
 * Decides when the native queue must take over from YouTube's own autoplay /
 * up-next navigation. YouTube can change the watch id without a reliable
 * HTML5 `ended` event, so callers combine end signals with this policy.
 */
object QueueAdvancePolicy {
    /**
     * True when an incoming player video id is not the one we intentionally
     * opened and a queued successor exists — YouTube preempted our advance.
     */
    fun shouldForceQueueAdvance(
        incomingVideoId: String?,
        currentVideoId: String?,
        expectedVideoId: String?,
        nextQueuedVideoId: String?,
    ): Boolean {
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
