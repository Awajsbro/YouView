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
                videoWidth = 920.0,
                videoHeight = 0.0,
                playerWidth = 920.0,
                playerHeight = 414.0,
            ),
        )
        assertEquals(
            "video-zero",
            VideoSizeCheckPolicy.detail(920.0, 0.0, 920.0, 414.0),
        )
    }

    @Test
    fun acceptsLetterboxedFit() {
        assertTrue(
            VideoSizeCheckPolicy.isAcceptable(
                videoWidth = 736.0,
                videoHeight = 414.0,
                playerWidth = 920.0,
                playerHeight = 414.0,
            ),
        )
        assertEquals(
            "fit",
            VideoSizeCheckPolicy.detail(736.0, 414.0, 920.0, 414.0),
        )
    }

    @Test
    fun rejectsOverflowCrop() {
        assertFalse(
            VideoSizeCheckPolicy.isAcceptable(
                videoWidth = 920.0,
                videoHeight = 430.0,
                playerWidth = 920.0,
                playerHeight = 414.0,
            ),
        )
        assertEquals(
            "video-overflow",
            VideoSizeCheckPolicy.detail(920.0, 430.0, 920.0, 414.0),
        )
    }
}
