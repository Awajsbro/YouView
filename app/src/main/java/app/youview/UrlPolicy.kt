package app.youview

import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Keeps navigation inside YouTube plus the Google sign-in flow.
 * External http(s) links (description redirects, target=_blank) are classified
 * for opening in the system browser — never loaded in-app.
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

    // Official Google country domains (https://www.google.com/supported_domains).
    // Exact suffixes only — never a loose "google.*" regex (blocks google.xyz / google.ca.evil.com).
    private val googleCountryHosts: Set<String> = setOf(
        "google.com", "google.ad", "google.ae", "google.com.af",
        "google.com.ag", "google.al", "google.am", "google.co.ao",
        "google.com.ar", "google.as", "google.at", "google.com.au",
        "google.az", "google.ba", "google.com.bd", "google.be",
        "google.bf", "google.bg", "google.com.bh", "google.bi",
        "google.bj", "google.com.bn", "google.com.bo", "google.com.br",
        "google.bs", "google.bt", "google.co.bw", "google.by",
        "google.com.bz", "google.ca", "google.cd", "google.cf",
        "google.cg", "google.ch", "google.ci", "google.co.ck",
        "google.cl", "google.cm", "google.cn", "google.com.co",
        "google.co.cr", "google.com.cu", "google.cv", "google.com.cy",
        "google.cz", "google.de", "google.dj", "google.dk",
        "google.dm", "google.com.do", "google.dz", "google.com.ec",
        "google.ee", "google.com.eg", "google.es", "google.com.et",
        "google.fi", "google.com.fj", "google.fm", "google.fr",
        "google.ga", "google.ge", "google.gg", "google.com.gh",
        "google.com.gi", "google.gl", "google.gm", "google.gr",
        "google.com.gt", "google.gy", "google.com.hk", "google.hn",
        "google.hr", "google.ht", "google.hu", "google.co.id",
        "google.ie", "google.co.il", "google.im", "google.co.in",
        "google.iq", "google.is", "google.it", "google.je",
        "google.com.jm", "google.jo", "google.co.jp", "google.co.ke",
        "google.com.kh", "google.ki", "google.kg", "google.co.kr",
        "google.com.kw", "google.kz", "google.la", "google.com.lb",
        "google.li", "google.lk", "google.co.ls", "google.lt",
        "google.lu", "google.lv", "google.com.ly", "google.co.ma",
        "google.md", "google.me", "google.mg", "google.mk",
        "google.ml", "google.com.mm", "google.mn", "google.com.mt",
        "google.mu", "google.mv", "google.mw", "google.com.mx",
        "google.com.my", "google.co.mz", "google.com.na", "google.com.ng",
        "google.com.ni", "google.ne", "google.nl", "google.no",
        "google.com.np", "google.nr", "google.nu", "google.co.nz",
        "google.com.om", "google.com.pa", "google.com.pe", "google.com.pg",
        "google.com.ph", "google.com.pk", "google.pl", "google.pn",
        "google.com.pr", "google.ps", "google.pt", "google.com.py",
        "google.com.qa", "google.ro", "google.ru", "google.rw",
        "google.com.sa", "google.com.sb", "google.sc", "google.se",
        "google.com.sg", "google.sh", "google.si", "google.sk",
        "google.com.sl", "google.sn", "google.so", "google.sm",
        "google.sr", "google.st", "google.com.sv", "google.td",
        "google.tg", "google.co.th", "google.com.tj", "google.tl",
        "google.tm", "google.tn", "google.to", "google.com.tr",
        "google.tt", "google.com.tw", "google.co.tz", "google.com.ua",
        "google.co.ug", "google.co.uk", "google.com.uy", "google.co.uz",
        "google.com.vc", "google.co.ve", "google.co.vi", "google.com.vn",
        "google.vu", "google.ws", "google.rs", "google.co.za",
        "google.co.zm", "google.co.zw", "google.cat",
    )

    data class ParsedUrl(
        val scheme: String,
        val host: String,
        val path: String,
        val query: String?,
    )

    /** Scheme + host only — safe for logs (no query / path secrets). */
    fun describeForLog(raw: String?): String {
        if (raw.isNullOrBlank()) return "(empty)"
        if (raw.startsWith("about:") || raw.startsWith("blob:") || raw.startsWith("data:")) {
            return raw.substringBefore(':') + ":"
        }
        val parsed = parse(raw) ?: return "(unparseable)"
        return parsed.scheme + "://" + parsed.host
    }

    /** Host only for external-open logs. */
    fun hostForLog(raw: String?): String {
        if (raw.isNullOrBlank()) return "(empty)"
        val parsed = parse(raw) ?: return "(unparseable)"
        return parsed.host
    }

    fun isAllowed(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        if (raw.startsWith("about:") || raw.startsWith("blob:") || raw.startsWith("data:")) return true
        val uri = parse(raw) ?: return false
        if (uri.scheme != "https" && uri.scheme != "http") return false
        return isAllowedHost(uri.host)
    }

    fun isAllowedHost(hostRaw: String?): Boolean {
        val host = hostRaw?.lowercase(Locale.US) ?: return false
        if (host.isBlank()) return false
        if (allowedHostSuffixes.any { suffix -> host == suffix || host.endsWith(".$suffix") }) {
            return true
        }
        return googleCountryHosts.any { suffix -> host == suffix || host.endsWith(".$suffix") }
    }

    fun isHttpOrHttps(raw: String?): Boolean {
        val uri = parse(raw ?: return false) ?: return false
        return uri.scheme == "http" || uri.scheme == "https"
    }

    /**
     * True for YouTube's click-wrap redirect used by description / card links:
     * `https://www.youtube.com/redirect?...&q=<encoded>` (also m.youtube.com).
     */
    fun isYoutubeOutboundRedirect(raw: String?): Boolean {
        val uri = parse(raw ?: return false) ?: return false
        if (!isYoutubePropertyHost(uri.host)) return false
        val path = uri.path.trimEnd('/')
        return path == "/redirect" || path.endsWith("/redirect")
    }

    /**
     * If [raw] should leave the app, returns the http(s) URL to open externally.
     * - YouTube `/redirect?q=` → unwrap; keep null when target is in-policy (YouTube/Google).
     * - Direct external http(s) → the URL itself.
     * Never returns intent:/javascript:/file:/content: or other non-http(s) schemes.
     */
    fun externalBrowserUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        if (isYoutubeOutboundRedirect(raw)) {
            val target = unwrapYoutubeRedirectTarget(raw) ?: return null
            if (!isHttpOrHttps(target)) return null
            // Stay in-app for YouTube / Google sign-in destinations.
            if (isAllowed(target)) return null
            return target
        }
        if (!isHttpOrHttps(raw)) return null
        if (isAllowed(raw)) return null
        return raw.trim()
    }

    /** Decode the `q` (or `redir_url`) query param from a YouTube outbound redirect. */
    fun unwrapYoutubeRedirectTarget(raw: String?): String? {
        val uri = parse(raw ?: return null) ?: return null
        if (!isYoutubeOutboundRedirect(raw)) return null
        val encoded = queryParam(uri, "q")
            ?: queryParam(uri, "redir_url")
            ?: return null
        return decodeQueryComponent(encoded)?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun isWatchUrl(raw: String?): Boolean {
        val uri = parse(raw ?: return false) ?: return false
        val host = uri.host
        if (!(host == "youtu.be" || host.endsWith("youtube.com"))) return false
        val path = uri.path
        if (host == "youtu.be" && path.length > 1) return true
        if (path.startsWith("/watch")) return true
        if (path.startsWith("/shorts/")) return true
        if (path.startsWith("/live/")) return true
        if (path.startsWith("/embed/")) return true
        return queryParam(uri, "v") != null && (path.isEmpty() || path == "/")
    }

    fun videoId(raw: String?): String? {
        val uri = parse(raw ?: return null) ?: return null
        val host = uri.host
        queryParam(uri, "v")?.let { if (it.isNotBlank()) return it }
        val path = uri.path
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

    fun watchUrl(videoId: String, startSeconds: Int? = null): String {
        val base = "https://m.youtube.com/watch?v=$videoId"
        val start = startSeconds?.takeIf { it > 0 } ?: return base
        return "$base&t=${start}s"
    }

    /**
     * Clean watch URL: keep video id + resume (`t` / `start`), drop Mix/radio
     * playlist params that bury the player under YouTube sheets.
     */
    fun canonicalWatchUrl(raw: String?): String? {
        val id = videoId(raw) ?: return null
        return watchUrl(id, startSeconds(raw))
    }

    /**
     * Seconds from `t=` / `start=` query params. Supports `123`, `123s`, and
     * `1h2m3s` forms YouTube uses in share links.
     */
    fun startSeconds(raw: String?): Int? {
        val uri = parse(raw ?: return null) ?: return null
        val t = queryParam(uri, "t") ?: queryParam(uri, "start") ?: return null
        return parseTimestampSeconds(t)
    }

    fun parseTimestampSeconds(raw: String): Int? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        value.toIntOrNull()?.takeIf { it >= 0 }?.let { return it }
        if (value.endsWith("s", ignoreCase = true) && !value.contains('h', true) && !value.contains('m', true)) {
            return value.dropLast(1).toIntOrNull()?.takeIf { it >= 0 }
        }
        var total = 0
        var matched = false
        val regex = Regex("(\\d+)(h|m|s)", RegexOption.IGNORE_CASE)
        for (match in regex.findAll(value)) {
            matched = true
            val amount = match.groupValues[1].toIntOrNull() ?: continue
            when (match.groupValues[2].lowercase(Locale.US)) {
                "h" -> total += amount * 3600
                "m" -> total += amount * 60
                "s" -> total += amount
            }
        }
        return if (matched && total >= 0) total else null
    }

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

    /**
     * Tolerant http(s) parser. Avoids [java.net.URI] failures on `| { } ^` and
     * incomplete escapes, while rejecting backslash / userinfo host-confusion.
     */
    fun parse(raw: String): ParsedUrl? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        // Backslash authority tricks (https://evil.com\youtube.com) — reject.
        if (s.indexOf('\\') >= 0) return null

        val schemeSep = s.indexOf("://")
        if (schemeSep <= 0) return null
        val scheme = s.substring(0, schemeSep).lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") return null

        val afterScheme = s.substring(schemeSep + 3)
        if (afterScheme.isEmpty()) return null

        val authEnd = afterScheme.indexOfFirst { c -> c == '/' || c == '?' || c == '#' }
            .let { if (it < 0) afterScheme.length else it }
        val authority = afterScheme.substring(0, authEnd)
        if (authority.isEmpty()) return null
        // Reject userinfo (https://youtube.com@evil.com / https://evil@youtube.com).
        if (authority.indexOf('@') >= 0) return null

        val host = extractHost(authority) ?: return null
        if (!isPlausibleHost(host)) return null

        val remainder = afterScheme.substring(authEnd)
        val path: String
        val query: String?
        when {
            remainder.isEmpty() || remainder.startsWith("#") -> {
                path = "/"
                query = null
            }
            remainder.startsWith("?") -> {
                path = "/"
                query = remainder.substring(1).substringBefore('#')
            }
            else -> {
                val pathPart = remainder.substringBefore('?').substringBefore('#')
                path = if (pathPart.isEmpty()) "/" else pathPart
                val qIdx = remainder.indexOf('?')
                query = if (qIdx >= 0) remainder.substring(qIdx + 1).substringBefore('#') else null
            }
        }
        return ParsedUrl(scheme, host, path, query)
    }

    private fun isYoutubePropertyHost(host: String): Boolean {
        val h = host.lowercase(Locale.US)
        return h == "youtu.be" ||
            h == "youtube.com" ||
            h.endsWith(".youtube.com") ||
            h == "youtube-nocookie.com" ||
            h.endsWith(".youtube-nocookie.com")
    }

    private fun extractHost(authority: String): String? {
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close <= 1) return null
            return authority.substring(1, close).lowercase(Locale.US)
        }
        val host = authority.substringBefore(':').lowercase(Locale.US)
        return host.ifBlank { null }
    }

    private fun isPlausibleHost(host: String): Boolean {
        if (host.isBlank() || host.startsWith(".") || host.endsWith(".") || host.contains("..")) {
            return false
        }
        // IPv6 literals already stripped of brackets.
        if (host.indexOf(':') >= 0) {
            return host.all { it.isDigit() || it in "abcdef:" }
        }
        // DNS labels: letters, digits, hyphen, dot only.
        return host.all { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' }
    }

    private fun queryParam(uri: ParsedUrl, name: String): String? {
        val query = uri.query ?: return null
        return query.split('&').firstNotNullOfOrNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) return@firstNotNullOfOrNull null
            val key = decodeQueryComponent(pair.substring(0, idx)) ?: pair.substring(0, idx)
            if (key == name) pair.substring(idx + 1) else null
        }
    }

    private fun decodeQueryComponent(raw: String): String? {
        var current = raw.replace('+', ' ')
        // YouTube sometimes double-encodes; decode up to twice.
        repeat(2) {
            try {
                val next = URLDecoder.decode(current, StandardCharsets.UTF_8.name())
                if (next == current) return current
                current = next
            } catch (_: IllegalArgumentException) {
                // Incomplete % escape — keep the best effort so far.
                return current.ifBlank { null }
            }
        }
        return current.ifBlank { null }
    }

    /** Test helper — size of the embedded supported_domains set. */
    fun googleCountryHostCountForTest(): Int = googleCountryHosts.size
}

enum class HomeTab { HOME, SHORTS, SUBSCRIPTIONS, SEARCH, LIBRARY }
