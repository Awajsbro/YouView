package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserPausePolicyTest {
    @Test
    fun touchPauseAlwaysSticksEvenDuringGrace() {
        assertTrue(
            UserPausePolicy.isUserInitiated(
                reason = "user-touch-pause",
                msSinceTrustedInput = null,
            ),
        )
        assertFalse(
            UserPausePolicy.shouldIgnoreTransient(
                reason = "user-touch-pause",
                msSinceTrustedInput = 200L,
                inGrace = true,
                forcePlayArmed = true,
                pauseId = "abc",
                expectedId = "abc",
            ),
        )
    }

    @Test
    fun recentTrustedInputMarksUserIntent() {
        assertTrue(
            UserPausePolicy.isUserInitiated(
                reason = "video-pause",
                msSinceTrustedInput = 400L,
            ),
        )
        assertFalse(
            UserPausePolicy.shouldIgnoreTransient(
                reason = "video-pause",
                msSinceTrustedInput = 400L,
                inGrace = true,
                forcePlayArmed = true,
                pauseId = "abc",
                expectedId = "abc",
            ),
        )
    }

    @Test
    fun loadChurnWithoutTouchIsIgnoredDuringGrace() {
        assertTrue(
            UserPausePolicy.shouldIgnoreTransient(
                reason = "video-pause",
                msSinceTrustedInput = null,
                inGrace = true,
                forcePlayArmed = true,
                pauseId = "abc",
                expectedId = "abc",
            ),
        )
        assertTrue(
            UserPausePolicy.shouldIgnoreTransient(
                reason = "video-pause",
                msSinceTrustedInput = 5_000L,
                inGrace = false,
                forcePlayArmed = false,
                pauseId = "old",
                expectedId = "new",
            ),
        )
    }
}
