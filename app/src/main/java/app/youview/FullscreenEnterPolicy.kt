package app.youview

/**
 * Decision helpers for entering YouTube fullscreen from sensor / native retries.
 * Native must never blind-tap the video surface (double-tap seek / pause).
 */
object FullscreenEnterPolicy {
    const val MAX_ATTEMPTS = 3
    /** Hard cap on trusted taps after focused-tab denials (never blind video taps). */
    const val MAX_NATIVE_TAPS = 2

    /** Only a known, visible fullscreen control may receive a native tap. */
    fun allowNativeTap(
        buttonVisible: Boolean,
        attemptsUsed: Int,
        youtubeFullscreenOk: Boolean,
    ): Boolean {
        if (youtubeFullscreenOk) return false
        if (attemptsUsed >= MAX_NATIVE_TAPS) return false
        return buttonVisible
    }

    /** Verify failures must not recursively re-enter the tap path. */
    fun allowVerifyRetryLoop(): Boolean = false

    fun allowBlindVideoCenterTap(): Boolean = false

    fun remainingAttempts(attemptsUsed: Int): Int =
        (MAX_ATTEMPTS - attemptsUsed).coerceAtLeast(0)
}
