package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueAdvancePolicyTest {
    @Test
    fun forcesAdvanceWhenYoutubeJumpsAfterEnd() {
        assertTrue(
            QueueAdvancePolicy.shouldForceQueueAdvance(
                incomingVideoId = "related",
                currentVideoId = "a",
                expectedVideoId = "a",
                nextQueuedVideoId = "b",
                currentReachedEnd = true,
            ),
        )
    }

    @Test
    fun ignoresPreemptWhenCurrentDidNotReachEnd() {
        assertFalse(
            QueueAdvancePolicy.shouldForceQueueAdvance(
                incomingVideoId = "related",
                currentVideoId = "a",
                expectedVideoId = "a",
                nextQueuedVideoId = "b",
                currentReachedEnd = false,
            ),
        )
    }

    @Test
    fun ignoresStaleStateAfterManualOpen() {
        // User opened H; stale state still reports previous related id.
        assertFalse(
            QueueAdvancePolicy.shouldForceQueueAdvance(
                incomingVideoId = "stale",
                currentVideoId = "H",
                expectedVideoId = "H",
                nextQueuedVideoId = "b",
                currentReachedEnd = false,
            ),
        )
    }

    @Test
    fun allowsIntentionalOpenAndQueuedSuccessor() {
        assertFalse(
            QueueAdvancePolicy.shouldForceQueueAdvance(
                incomingVideoId = "b",
                currentVideoId = "a",
                expectedVideoId = "b",
                nextQueuedVideoId = "b",
                currentReachedEnd = true,
            ),
        )
        assertFalse(
            QueueAdvancePolicy.shouldForceQueueAdvance(
                incomingVideoId = "b",
                currentVideoId = "a",
                expectedVideoId = null,
                nextQueuedVideoId = "b",
                currentReachedEnd = true,
            ),
        )
    }

    @Test
    fun ignoresWhenNoQueuedSuccessor() {
        assertFalse(
            QueueAdvancePolicy.shouldForceQueueAdvance(
                incomingVideoId = "related",
                currentVideoId = "a",
                expectedVideoId = "a",
                nextQueuedVideoId = null,
                currentReachedEnd = true,
            ),
        )
    }
}
