package app.youview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullscreenEnterPolicyTest {
    @Test
    fun nativeTapRequiresVisibleButton() {
        assertFalse(
            FullscreenEnterPolicy.allowNativeTap(
                buttonVisible = false,
                attemptsUsed = 0,
                youtubeFullscreenOk = false,
            ),
        )
        assertTrue(
            FullscreenEnterPolicy.allowNativeTap(
                buttonVisible = true,
                attemptsUsed = 0,
                youtubeFullscreenOk = false,
            ),
        )
    }

    @Test
    fun nativeTapStopsAfterBudgetOrSuccess() {
        assertFalse(
            FullscreenEnterPolicy.allowNativeTap(
                buttonVisible = true,
                attemptsUsed = FullscreenEnterPolicy.MAX_NATIVE_TAPS,
                youtubeFullscreenOk = false,
            ),
        )
        assertFalse(
            FullscreenEnterPolicy.allowNativeTap(
                buttonVisible = true,
                attemptsUsed = 0,
                youtubeFullscreenOk = true,
            ),
        )
        assertEquals(1, FullscreenEnterPolicy.remainingAttempts(2))
    }

    @Test
    fun neverBlindTapOrVerifyLoop() {
        assertFalse(FullscreenEnterPolicy.allowBlindVideoCenterTap())
        assertFalse(FullscreenEnterPolicy.allowVerifyRetryLoop())
    }
}
