package app.youview

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetSocketAddress

class HttpRedirectsTest {
    @Test
    fun followsRedirectChainToBody() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/latest") { exchange ->
            exchange.responseHeaders.add("Location", "/releases/download/v2/update-manifest.json")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/releases/download/v2/update-manifest.json") { exchange ->
            exchange.responseHeaders.add("Location", "/cdn/update-manifest.json")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/cdn/update-manifest.json") { exchange ->
            val body = """{"versionCode":2}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/latest"
            val connection = HttpRedirects.open(url, 2000, 2000, allowHttp = true)
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            connection.disconnect()
            assertEquals("""{"versionCode":2}""", body)
        } finally {
            server.stop(0)
        }
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsHttpWithoutAllowFlag() {
        HttpRedirects.open("http://example.test/update-manifest.json", 1000, 1000)
    }
}
