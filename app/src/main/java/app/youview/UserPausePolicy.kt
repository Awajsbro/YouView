package app.youview

/**
 * Distinguishes a real in-player pause (recent touch/click) from load / advance
 * churn that must not sticky-lock playback during force-play grace.
 */
object UserPausePolicy {
    const val TRUSTED_INPUT_WINDOW_MS = 1_000L

    fun isUserInitiated(
        reason: String,
        msSinceTrustedInput: Long?,
    ): Boolean {
        if (reason == "user-touch-pause" ||
            reason == "notification" ||
            reason == "user" ||
            reason.startsWith("user-")
        ) {
            return true
        }
        val ms = msSinceTrustedInput ?: return false
        return ms in 0 until TRUSTED_INPUT_WINDOW_MS
    }

    /**
     * Transient pauses (cold load, queue advance, post-confirm grace) are ignored
     * unless they follow a trusted user input on the player.
     */
    fun shouldIgnoreTransient(
        reason: String,
        msSinceTrustedInput: Long?,
        inGrace: Boolean,
        forcePlayArmed: Boolean,
        pauseId: String,
        expectedId: String?,
    ): Boolean {
        if (isUserInitiated(reason, msSinceTrustedInput)) return false
        if (reason != "video-pause" && reason != "native-pause") {
            if (reason == "notification") return false
        }
        if (inGrace || forcePlayArmed) return true
        if (!expectedId.isNullOrBlank() &&
            pauseId.isNotBlank() &&
            pauseId != expectedId
        ) {
            return true
        }
        return false
    }
}
