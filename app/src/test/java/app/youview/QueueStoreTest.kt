package app.youview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class QueueStoreTest {
    @Test
    fun persistsReorderAndAdvance() {
        val file = File.createTempFile("queue", ".json")
        file.deleteOnExit()
        val store = QueueStore(file)
        store.add(QueueItem("a", "A", UrlPolicy.watchUrl("a")))
        store.add(QueueItem("b", "B", UrlPolicy.watchUrl("b")))
        store.add(QueueItem("c", "C", UrlPolicy.watchUrl("c")))
        assertTrue(store.move(2, 0))
        assertEquals(listOf("c", "a", "b"), store.snapshot().map { it.videoId })
        store.setCurrentById("c")
        assertEquals("a", store.playNext()?.videoId)

        val reloaded = QueueStore(file)
        assertEquals(listOf("c", "a", "b"), reloaded.snapshot().map { it.videoId })
        assertEquals("a", reloaded.current()?.videoId)
        reloaded.removeAt(1)
        assertEquals(listOf("c", "b"), reloaded.snapshot().map { it.videoId })
        assertNull(reloaded.playNext())
    }
}
