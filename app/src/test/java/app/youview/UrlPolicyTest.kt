package app.youview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

class UrlPolicyTest {
    @Test
    fun allowsYoutubeAndGoogleSignIn() {
        assertTrue(UrlPolicy.isAllowed("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(UrlPolicy.isAllowed("https://accounts.google.com/ServiceLogin"))
        assertTrue(UrlPolicy.isAllowed("https://i.ytimg.com/vi/abc/hqdefault.jpg"))
    }

    @Test
    fun allowsOfficialGoogleCountryDomains() {
        assertTrue(UrlPolicy.isAllowed("https://accounts.google.ca/accounts/SetSID"))
        assertTrue(UrlPolicy.isAllowed("https://accounts.google.fr/signin"))
        assertTrue(UrlPolicy.isAllowed("https://www.google.co.uk/"))
        assertTrue(UrlPolicy.isAllowed("https://accounts.google.co.jp/ServiceLogin"))
        assertEquals(187, UrlPolicy.googleCountryHostCountForTest())
    }

    @Test
    fun rejectsLookalikeGoogleHosts() {
        assertFalse(UrlPolicy.isAllowed("https://google.xyz/"))
        assertFalse(UrlPolicy.isAllowed("https://google.ca.evil.com/"))
        assertFalse(UrlPolicy.isAllowed("https://notgoogle.com/"))
        assertFalse(UrlPolicy.isAllowed("https://evil.youtube.com.attacker.test/"))
        assertFalse(UrlPolicy.isAllowed("https://example.com/"))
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
    fun canonicalWatchUrlKeepsStartDropsMix() {
        assertEquals(
            "https://m.youtube.com/watch?v=abc123&t=90s",
            UrlPolicy.canonicalWatchUrl("https://m.youtube.com/watch?v=abc123&t=90&list=RDxyz&start_radio=1"),
        )
        assertEquals(
            "https://m.youtube.com/watch?v=abc123&t=3723s",
            UrlPolicy.canonicalWatchUrl("https://youtu.be/abc123?t=1h2m3s"),
        )
        assertEquals(
            "https://m.youtube.com/watch?v=abc123",
            UrlPolicy.canonicalWatchUrl("https://m.youtube.com/watch?v=abc123&list=RDxyz"),
        )
        assertEquals(90, UrlPolicy.startSeconds("https://m.youtube.com/watch?v=x&start=90"))
        assertEquals(125, UrlPolicy.parseTimestampSeconds("2m5s"))
    }

    @Test
    fun thumbnailUrlUsesYtimg() {
        assertEquals(
            "https://i.ytimg.com/vi/abc123/mqdefault.jpg",
            UrlPolicy.thumbnailUrl("abc123"),
        )
        assertTrue(UrlPolicy.isAllowed(UrlPolicy.thumbnailUrl("abc123")))
    }

    @Test
    fun parseToleratesUnsafeUriCharacters() {
        val withPipe = UrlPolicy.parse("https://m.youtube.com/results?search_query=a|b")
        assertNotNull(withPipe)
        assertEquals("m.youtube.com", withPipe!!.host)
        assertTrue(withPipe.query!!.contains("a|b"))

        val withBraces = UrlPolicy.parse("https://www.youtube.com/redirect?q=https://example.com/{x}")
        assertNotNull(withBraces)
        assertEquals("www.youtube.com", withBraces!!.host)

        val withCaret = UrlPolicy.parse("https://m.youtube.com/watch?v=abc^def")
        assertNotNull(withCaret)

        val badEscape = UrlPolicy.parse("https://m.youtube.com/watch?v=%zz")
        assertNotNull(badEscape)
        assertTrue(UrlPolicy.isAllowed("https://m.youtube.com/watch?v=%zz"))
    }

    @Test
    fun parseRejectsHostConfusion() {
        assertNull(UrlPolicy.parse("https://evil.com\\youtube.com/"))
        assertNull(UrlPolicy.parse("https://youtube.com@evil.com/"))
        assertNull(UrlPolicy.parse("https://evil@youtube.com/"))
        assertFalse(UrlPolicy.isAllowed("https://evil.com\\youtube.com/"))
        assertFalse(UrlPolicy.isAllowed("https://youtube.com@evil.com/"))
    }

    @Test
    fun describeForLogOmitsQuery() {
        assertEquals(
            "https://accounts.google.ca",
            UrlPolicy.describeForLog("https://accounts.google.ca/accounts/SetSID?foo=bar&token=secret"),
        )
        assertEquals("(unparseable)", UrlPolicy.describeForLog("https://evil.com\\youtube.com"))
    }

    @Test
    fun unwrapsYoutubeRedirectToExternal() {
        val target = "https://example.com/path?x=1"
        val encoded = URLEncoder.encode(target, "UTF-8")
        val redirect = "https://www.youtube.com/redirect?event=video_description&q=$encoded"
        assertTrue(UrlPolicy.isYoutubeOutboundRedirect(redirect))
        assertEquals(target, UrlPolicy.unwrapYoutubeRedirectTarget(redirect))
        assertEquals(target, UrlPolicy.externalBrowserUrl(redirect))

        val mobile = "https://m.youtube.com/redirect?q=$encoded"
        assertEquals(target, UrlPolicy.externalBrowserUrl(mobile))
    }

    @Test
    fun youtubeRedirectToYoutubeStaysInApp() {
        val target = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
        val encoded = URLEncoder.encode(target, "UTF-8")
        val redirect = "https://www.youtube.com/redirect?q=$encoded"
        assertNull(UrlPolicy.externalBrowserUrl(redirect))
        assertTrue(UrlPolicy.isAllowed(redirect))
    }

    @Test
    fun youtubeRedirectToGoogleStaysInApp() {
        val target = "https://accounts.google.ca/ServiceLogin"
        val encoded = URLEncoder.encode(target, "UTF-8")
        val redirect = "https://www.youtube.com/redirect?q=$encoded"
        assertNull(UrlPolicy.externalBrowserUrl(redirect))
    }

    @Test
    fun directExternalHttpOpensExternally() {
        assertEquals("https://example.com/page", UrlPolicy.externalBrowserUrl("https://example.com/page"))
        assertEquals("http://example.org/", UrlPolicy.externalBrowserUrl("http://example.org/"))
        assertNull(UrlPolicy.externalBrowserUrl("https://m.youtube.com/"))
        assertNull(UrlPolicy.externalBrowserUrl("https://accounts.google.com/"))
    }

    @Test
    fun rejectsDangerousSchemesForExternalOpen() {
        assertNull(UrlPolicy.externalBrowserUrl("intent://scan/#Intent;scheme=zxing;end"))
        assertNull(UrlPolicy.externalBrowserUrl("javascript:alert(1)"))
        assertNull(UrlPolicy.externalBrowserUrl("file:///sdcard/secret"))
        assertNull(UrlPolicy.externalBrowserUrl("content://com.android.providers/open"))
        assertNull(UrlPolicy.externalBrowserUrl("about:blank"))
        assertFalse(UrlPolicy.isHttpOrHttps("intent://host"))
        assertFalse(UrlPolicy.isHttpOrHttps("javascript:alert(1)"))
    }

    @Test
    fun hostForLogIsHostOnly() {
        assertEquals("example.com", UrlPolicy.hostForLog("https://example.com/a?b=1"))
        assertEquals("www.youtube.com", UrlPolicy.hostForLog("https://www.youtube.com/redirect?q=x"))
    }
}
