package app.youview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TitleSanitizeTest {
    @Test
    fun rejectsYoutubePlaceholder() {
        assertEquals("", MainActivity.sanitizeTitle("YouTube"))
        assertEquals("", MainActivity.sanitizeTitle("youtube"))
        assertEquals("", MainActivity.sanitizeTitle("YouTube - YouTube"))
        assertEquals("", MainActivity.sanitizeTitle("  "))
        assertEquals("", MainActivity.sanitizeTitle(null))
    }

    @Test
    fun stripsSuffixAndKeepsRealTitle() {
        assertEquals(
            "Airport VIP Lounge Secret",
            MainActivity.sanitizeTitle("Airport VIP Lounge Secret - YouTube"),
        )
        assertEquals("Real Title", MainActivity.sanitizeTitle("Real Title"))
    }

    @Test
    fun queueNeverPersistsYoutubePlaceholder() {
        val file = File.createTempFile("queue-title", ".json")
        file.deleteOnExit()
        val store = QueueStore(file)
        store.ensureNowPlaying(QueueItem("abc", "YouTube", UrlPolicy.watchUrl("abc")))
        assertEquals("abc", store.nowPlaying()?.title)

        assertFalse(store.updateTitle("abc", "YouTube"))
        assertEquals("abc", store.nowPlaying()?.title)

        assertTrue(store.updateTitle("abc", "Airport VIP Lounge Secret"))
        assertEquals("Airport VIP Lounge Secret", store.nowPlaying()?.title)

        // Later ensureNowPlaying with placeholder must not wipe the real title.
        store.ensureNowPlaying(QueueItem("abc", "YouTube", UrlPolicy.watchUrl("abc")))
        assertEquals("Airport VIP Lounge Secret", store.nowPlaying()?.title)
    }
}
