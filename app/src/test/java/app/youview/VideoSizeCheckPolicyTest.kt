package app.youview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSizeCheckPolicyTest {
    @Test
    fun rejectsZeroHeightVideo() {
        assertFalse(
            VideoSizeCheckPolicy.isAcceptable(
                videoLeft = 0.0, videoTop = 0.0, videoWidth = 920.0, videoHeight = 0.0,
                playerLeft = 0.0, playerTop = 0.0, playerWidth = 920.0, playerHeight = 414.0,
                viewportWidth = 920.0, viewportHeight = 414.0,
            ),
        )
        assertEquals(
            "video-zero",
            VideoSizeCheckPolicy.detail(
                0.0, 0.0, 920.0, 0.0,
                0.0, 0.0, 920.0, 414.0,
                920.0, 414.0,
            ),
        )
    }

    @Test
    fun rejectsNegativeTopOutsidePlayer() {
        assertEquals(
            "outside-player",
            VideoSizeCheckPolicy.detail(
                videoLeft = 0.0, videoTop = -414.0, videoWidth = 920.0, videoHeight = 414.0,
                playerLeft = 0.0, playerTop = 0.0, playerWidth = 920.0, playerHeight = 414.0,
                viewportWidth = 920.0, viewportHeight = 414.0,
            ),
        )
    }

    @Test
    fun acceptsLetterboxedFit() {
        assertTrue(
            VideoSizeCheckPolicy.isAcceptable(
                videoLeft = 92.0, videoTop = 0.0, videoWidth = 736.0, videoHeight = 414.0,
                playerLeft = 0.0, playerTop = 0.0, playerWidth = 920.0, playerHeight = 414.0,
                viewportWidth = 920.0, viewportHeight = 414.0,
            ),
        )
        assertEquals(
            "fit",
            VideoSizeCheckPolicy.detail(
                92.0, 0.0, 736.0, 414.0,
                0.0, 0.0, 920.0, 414.0,
                920.0, 414.0,
            ),
        )
    }
}
