package com.helltar.twitchviewerbot.twitch

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThumbnailsTest {

    private val picture = byteArrayOf(1, 2, 3)

    private val server =
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/live.jpg") {
                val head = it.requestMethod == "HEAD"
                it.sendResponseHeaders(200, if (head) -1 else picture.size.toLong())
                if (!head) it.responseBody.write(picture)
                it.close()
            }

            createContext("/missing.jpg") {
                it.responseHeaders.add("Location", "/live.jpg")
                it.sendResponseHeaders(302, -1)
                it.close()
            }

            start()
        }

    private fun url(path: String) = "http://${server.address.hostString}:${server.address.port}/$path"

    @AfterTest
    fun stop() = server.stop(0)

    @Test
    fun `a thumbnail is found and downloaded`() = runBlocking {
        assertTrue(Thumbnails.exists(url("live.jpg")))
        assertContentEquals(picture, Thumbnails.download(url("live.jpg")))
    }

    @Test
    fun `the placeholder twitch redirects to is not a thumbnail`() = runBlocking {
        assertFalse(Thumbnails.exists(url("missing.jpg")))
        assertNull(Thumbnails.download(url("missing.jpg")))
    }

    @Test
    fun `a server that does not answer is no thumbnail either`() = runBlocking {
        val address = url("live.jpg")
        server.stop(0)

        assertFalse(Thumbnails.exists(address))
        assertNull(Thumbnails.download(address))
    }
}
