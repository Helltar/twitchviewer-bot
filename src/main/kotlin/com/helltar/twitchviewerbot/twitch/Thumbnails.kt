package com.helltar.twitchviewerbot.twitch

import com.helltar.twitchviewerbot.coroutines.runCatchingPreservingCancellation
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** The pictures Twitch keeps of live streams. A stream has none in its first minutes. */
object Thumbnails {

    private const val STATUS_OK = 200
    private val TIMEOUT: Duration = Duration.ofSeconds(10)

    private val log = KotlinLogging.logger {}

    // a missing thumbnail is a redirect to twitch's gray placeholder, so redirects must not be followed
    private val http =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(TIMEOUT)
            .build()

    suspend fun exists(url: String): Boolean =
        request(url) { method("HEAD", HttpRequest.BodyPublishers.noBody()) } != null

    /** The picture at [url], null when there is none or it could not be fetched. */
    suspend fun download(url: String): ByteArray? =
        request(url) { GET() }?.takeIf { it.isNotEmpty() }

    private suspend fun request(url: String, method: HttpRequest.Builder.() -> Unit): ByteArray? =
        runCatchingPreservingCancellation {
            val request = HttpRequest.newBuilder(URI(url)).timeout(TIMEOUT).apply(method).build()
            val response = runInterruptible(Dispatchers.IO) { http.send(request, HttpResponse.BodyHandlers.ofByteArray()) }

            if (response.statusCode() != STATUS_OK)
                log.info { "no thumbnail at $url: ${response.statusCode()}" }

            response.body().takeIf { response.statusCode() == STATUS_OK }
        }.getOrElse {
            log.warn { "could not fetch the thumbnail $url: $it" }
            null
        }
}
