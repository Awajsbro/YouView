package app.youview

import android.content.Context
import android.content.SharedPreferences

/**
 * Local resume backup when a watch URL has no `t=` / `start=`.
 * Never overrides an in-progress YouTube resume, and skips near-end positions.
 */
class PlaybackPositionStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun remember(videoId: String, positionSec: Double, durationSec: Double) {
        if (videoId.isBlank()) return
        if (!isWorthSaving(positionSec, durationSec)) {
            clear(videoId)
            return
        }
        prefs.edit()
            .putFloat(key(videoId), positionSec.toFloat())
            .putLong(KEY_UPDATED_PREFIX + videoId, System.currentTimeMillis())
            .apply()
    }

    /**
     * Seconds to seek when the player landed near zero without a URL timestamp.
     * Returns null when nothing useful is stored or the clip is nearly finished.
     */
    fun recall(videoId: String, durationSec: Double = Double.NaN): Int? {
        if (videoId.isBlank()) return null
        if (!prefs.contains(key(videoId))) return null
        val position = prefs.getFloat(key(videoId), 0f).toDouble()
        val duration = if (durationSec.isFinite() && durationSec > 0) durationSec else Double.NaN
        if (!isWorthSaving(position, duration)) {
            clear(videoId)
            return null
        }
        return position.toInt().coerceAtLeast(1)
    }

    fun clear(videoId: String) {
        if (videoId.isBlank()) return
        prefs.edit()
            .remove(key(videoId))
            .remove(KEY_UPDATED_PREFIX + videoId)
            .apply()
    }

    companion object {
        const val PREFS_NAME = "youview_playback_positions"
        private const val KEY_PREFIX = "pos_"
        private const val KEY_UPDATED_PREFIX = "upd_"
        /** Ignore tiny scrub positions (YouTube cold starts often sit under 2s). */
        const val MIN_SAVE_SECONDS = 5.0
        /** Do not resume into the last 8% / last 20s of a video. */
        const val END_MARGIN_SECONDS = 20.0
        const val END_MARGIN_FRACTION = 0.08

        fun isWorthSaving(positionSec: Double, durationSec: Double): Boolean {
            if (!positionSec.isFinite() || positionSec < MIN_SAVE_SECONDS) return false
            if (!durationSec.isFinite() || durationSec <= 0) {
                // Unknown duration: still keep mid-play positions.
                return true
            }
            val remaining = durationSec - positionSec
            if (remaining <= END_MARGIN_SECONDS) return false
            if (remaining / durationSec <= END_MARGIN_FRACTION) return false
            return true
        }

        private fun key(videoId: String): String = KEY_PREFIX + videoId
    }
}
