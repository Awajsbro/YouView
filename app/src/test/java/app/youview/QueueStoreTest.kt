package app.youview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class QueueStoreTest {
    @Test
    fun nowPlayingStaysFirstAndQueuedVideosSurviveOpen() {
        val file = File.createTempFile("queue", ".json")
        file.deleteOnExit()
        val store = QueueStore(file)
        store.ensureNowPlaying(QueueItem("a", "A", UrlPolicy.watchUrl("a")))
        assertTrue(store.addAfterCurrent(QueueItem("b", "B", UrlPolicy.watchUrl("b"))))
        assertTrue(store.addAfterCurrent(QueueItem("c", "C", UrlPolicy.watchUrl("c"))))
        assertEquals(listOf("a", "b", "c"), store.snapshot().map { it.videoId })
        assertEquals("a", store.nowPlaying()?.videoId)

        // Opening another video promotes it without dropping the queued ones.
        store.ensureNowPlaying(QueueItem("d", "D", UrlPolicy.watchUrl("d")))
        assertEquals(listOf("d", "a", "b", "c"), store.snapshot().map { it.videoId })
        assertEquals(0, store.currentIndex)

        assertFalse(store.addAfterCurrent(QueueItem("d", "D", UrlPolicy.watchUrl("d"))))
        assertEquals("a", store.playNext()?.videoId)
        assertEquals(listOf("a", "b", "c"), store.snapshot().map { it.videoId })
    }

    @Test
    fun migratesLegacyCurrentIndexToFront() {
        val file = File.createTempFile("queue-legacy", ".json")
        file.deleteOnExit()
        file.writeText(
            """
            {"currentIndex":2,"items":[
              {"videoId":"a","title":"A","url":"https://m.youtube.com/watch?v=a"},
              {"videoId":"b","title":"B","url":"https://m.youtube.com/watch?v=b"},
              {"videoId":"c","title":"C","url":"https://m.youtube.com/watch?v=c"}
            ]}
            """.trimIndent(),
        )
        val store = QueueStore(file)
        assertEquals(listOf("c", "a", "b"), store.snapshot().map { it.videoId })
        assertEquals(0, store.currentIndex)
        assertEquals("c", store.nowPlaying()?.videoId)
    }

    @Test
    fun persistsReorderAndAdvance() {
        val file = File.createTempFile("queue", ".json")
        file.deleteOnExit()
        val store = QueueStore(file)
        store.ensureNowPlaying(QueueItem("a", "A", UrlPolicy.watchUrl("a")))
        store.addAfterCurrent(QueueItem("b", "B", UrlPolicy.watchUrl("b")))
        store.addAfterCurrent(QueueItem("c", "C", UrlPolicy.watchUrl("c")))
        assertTrue(store.move(2, 1))
        assertEquals(listOf("a", "c", "b"), store.snapshot().map { it.videoId })
        assertEquals("c", store.playNext()?.videoId)

        val reloaded = QueueStore(file)
        assertEquals(listOf("c", "b"), reloaded.snapshot().map { it.videoId })
        assertEquals("c", reloaded.nowPlaying()?.videoId)
        reloaded.removeAt(0)
        assertEquals(listOf("b"), reloaded.snapshot().map { it.videoId })
        assertNull(reloaded.playNext())
    }
}
