package app.youview

import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

object HttpRedirects {
    private const val MAX_HOPS = 10
    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

    fun open(
        url: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        allowHttp: Boolean = false,
    ): HttpURLConnection {
        var current = url
        requireHttps(current, allowHttp)
        repeat(MAX_HOPS) {
            val connection = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                requestMethod = "GET"
                setRequestProperty("User-Agent", "youView-updater")
                setRequestProperty("Accept", "*/*")
            }
            val code = connection.responseCode
            if (code !in REDIRECT_CODES) {
                if (code !in 200..299) {
                    connection.disconnect()
                    throw IllegalStateException("HTTP $code for $current")
                }
                return connection
            }
            val location = connection.getHeaderField("Location")
            connection.disconnect()
            if (location.isNullOrBlank()) {
                throw IllegalStateException("Redirect without Location from $current")
            }
            current = URI(current).resolve(location).toString()
            requireHttps(current, allowHttp)
        }
        throw IllegalStateException("Too many redirects for $url")
    }

    private fun requireHttps(url: String, allowHttp: Boolean) {
        if (url.startsWith("https://")) return
        if (allowHttp && url.startsWith("http://")) return
        throw IllegalStateException("Refusing non-HTTPS URL $url")
    }
}
