package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueAdvancePolicyTest {
    @Test
    fun forcesAdvanceWhenYoutubeJumpsToUnrelatedId() {
        assertTrue(
            QueueAdvancePolicy.shouldForceQueueAdvance(
                incomingVideoId = "related",
                currentVideoId = "a",
                expectedVideoId = "a",
                nextQueuedVideoId = "b",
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
            ),
        )
        assertFalse(
            QueueAdvancePolicy.shouldForceQueueAdvance(
                incomingVideoId = "b",
                currentVideoId = "a",
                expectedVideoId = null,
                nextQueuedVideoId = "b",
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
            ),
        )
    }
}
