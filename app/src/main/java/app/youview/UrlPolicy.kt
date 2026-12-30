package app.youview

import java.net.URI

/**
 * Keeps navigation inside YouTube plus the Google sign-in flow.
 */
object UrlPolicy {
    private val allowedHostSuffixes = listOf(
        "youtube.com",
        "youtu.be",
        "youtube-nocookie.com",
        "youtubekids.com",
        "googlevideo.com",
        "ytimg.com",
        "ggpht.com",
        "google.com",
        "google.fr",
        "googleapis.com",
        "gstatic.com",
        "googleusercontent.com",
        "gvt1.com",
        "gvt2.com",
        "gvt3.com",
        "withgoogle.com",
        "googleadservices.com",
        "youtube.googleapis.com",
        "recaptcha.net",
        "gstatic.cn",
    )

    fun isAllowed(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        if (raw.startsWith("about:") || raw.startsWith("blob:") || raw.startsWith("data:")) return true
        val uri = parse(raw) ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "https" && scheme != "http") return false
        val host = uri.host?.lowercase() ?: return false
        return allowedHostSuffixes.any { suffix ->
            host == suffix || host.endsWith(".$suffix")
        }
    }

    fun isWatchUrl(raw: String?): Boolean {
        val uri = parse(raw ?: return false) ?: return false
        val host = uri.host?.lowercase() ?: return false
        if (!(host == "youtu.be" || host.endsWith("youtube.com"))) return false
        val path = uri.path ?: ""
        if (host == "youtu.be" && path.length > 1) return true
        if (path.startsWith("/watch")) return true
        if (path.startsWith("/shorts/")) return true
        if (path.startsWith("/live/")) return true
        if (path.startsWith("/embed/")) return true
        return queryParam(uri, "v") != null && (path.isEmpty() || path == "/")
    }

    fun videoId(raw: String?): String? {
        val uri = parse(raw ?: return null) ?: return null
        val host = uri.host?.lowercase() ?: return null
        queryParam(uri, "v")?.let { if (it.isNotBlank()) return it }
        val path = uri.path ?: return null
        if (host == "youtu.be") {
            val id = path.trim('/').substringBefore('/')
            return id.ifBlank { null }
        }
        val parts = path.trim('/').split('/')
        if (parts.size >= 2 && (parts[0] == "shorts" || parts[0] == "live" || parts[0] == "embed")) {
            return parts[1].ifBlank { null }
        }
        return null
    }

    fun watchUrl(videoId: String): String = "https://m.youtube.com/watch?v=$videoId"

    /**
     * Public thumbnail CDN used by the queue list (no auth).
     * mqdefault (~320×180) is small enough for near-instant row loads.
     */
    fun thumbnailUrl(videoId: String): String =
        "https://i.ytimg.com/vi/$videoId/mqdefault.jpg"

    fun tabUrl(tab: HomeTab): String = when (tab) {
        HomeTab.HOME -> "https://m.youtube.com/"
        HomeTab.SHORTS -> "https://m.youtube.com/shorts"
        HomeTab.SUBSCRIPTIONS -> "https://m.youtube.com/feed/subscriptions"
        HomeTab.SEARCH -> "https://m.youtube.com/"
        HomeTab.LIBRARY -> "https://m.youtube.com/feed/library"
    }

    private fun parse(raw: String): URI? = try {
        URI(raw)
    } catch (_: Exception) {
        null
    }

    private fun queryParam(uri: URI, name: String): String? {
        val query = uri.query ?: return null
        return query.split('&').firstNotNullOfOrNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) return@firstNotNullOfOrNull null
            val key = pair.substring(0, idx)
            if (key == name) pair.substring(idx + 1) else null
        }
    }
}

enum class HomeTab { HOME, SHORTS, SUBSCRIPTIONS, SEARCH, LIBRARY }
