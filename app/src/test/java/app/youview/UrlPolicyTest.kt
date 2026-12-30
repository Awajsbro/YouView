package app.youview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlPolicyTest {
    @Test
    fun allowsYoutubeAndGoogleSignIn() {
        assertTrue(UrlPolicy.isAllowed("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(UrlPolicy.isAllowed("https://accounts.google.com/ServiceLogin"))
        assertTrue(UrlPolicy.isAllowed("https://i.ytimg.com/vi/abc/hqdefault.jpg"))
    }

    @Test
    fun blocksOutsideNavigation() {
        assertFalse(UrlPolicy.isAllowed("https://example.com/"))
        assertFalse(UrlPolicy.isAllowed("https://evil.youtube.com.attacker.test/"))
    }

    @Test
    fun extractsVideoIds() {
        assertEquals("dQw4w9WgXcQ", UrlPolicy.videoId("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", UrlPolicy.videoId("https://youtu.be/dQw4w9WgXcQ"))
        assertTrue(UrlPolicy.isWatchUrl("https://m.youtube.com/shorts/dQw4w9WgXcQ"))
    }

    @Test
    fun thumbnailUrlUsesYtimg() {
        assertEquals(
            "https://i.ytimg.com/vi/abc123/hqdefault.jpg",
            UrlPolicy.thumbnailUrl("abc123"),
        )
        assertTrue(UrlPolicy.isAllowed(UrlPolicy.thumbnailUrl("abc123")))
    }
}
