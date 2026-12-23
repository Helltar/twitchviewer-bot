package com.helltar.twitchviewerbot.notifications

import com.annimon.tgbotsmodule.services.CommonAbsSender
import com.helltar.twitchviewerbot.bot.BotDependencies
import com.helltar.twitchviewerbot.commands.liveNotificationCaption
import com.helltar.twitchviewerbot.commands.twitch.menu.ChannelMenu
import com.helltar.twitchviewerbot.coroutines.runCatchingPreservingCancellation
import com.helltar.twitchviewerbot.database.dao.Subscriber
import com.helltar.twitchviewerbot.database.dao.channelsDao
import com.helltar.twitchviewerbot.database.dao.userChannelsDao
import com.helltar.twitchviewerbot.database.dao.usersDao
import com.helltar.twitchviewerbot.twitch.StreamInfo
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.*
import org.telegram.telegrambots.meta.api.methods.ParseMode
import org.telegram.telegrambots.meta.api.methods.send.SendMessage
import org.telegram.telegrambots.meta.api.methods.send.SendPhoto
import org.telegram.telegrambots.meta.api.objects.InputFile
import org.telegram.telegrambots.meta.api.objects.LinkPreviewOptions
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Tells users in private when a channel they asked for goes live. Once a minute it asks Twitch about every
 * channel with notifications on, each once however many users have it, and only those of users the bot can
 * write to; a new stream (see [NewStreams]) goes to each of them as the stream's thumbnail with clip buttons,
 * or as text when twitch has no thumbnail yet.
 */
class LiveNotifier(
    private val dependencies: BotDependencies,
    private val sender: CommonAbsSender
) {
    private companion object {
        val POLL_INTERVAL = 1.minutes

        // telegram lets a bot send about 30 messages a second across all chats
        val SEND_INTERVAL = 50.milliseconds

        const val MAX_SEND_ATTEMPTS = 3
        val MAX_RETRY_AFTER = 60.seconds
        val NETWORK_RETRY_DELAY = 3.seconds

        val THUMBNAIL_CHECK_TIMEOUT: Duration = Duration.ofSeconds(10)

        val log = KotlinLogging.logger {}
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val newStreams = NewStreams()

    // a missing thumbnail is a redirect to twitch's gray placeholder, so redirects must not be followed
    private val http =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(THUMBNAIL_CHECK_TIMEOUT)
            .build()

    fun start() {
        scope.launch {
            while (isActive) {
                runCatchingPreservingCancellation { poll() }
                    .onFailure { log.error(it) { "live notification poll failed" } }

                delay(POLL_INTERVAL)
            }
        }
    }

    private suspend fun poll() {
        val channels = userChannelsDao.watched()

        if (channels.isEmpty())
            return

        // a twitch failure throws, so the cycle is skipped and nothing is marked as seen
        val live = dependencies.twitchService.fetchActiveStreams(channels)
        val now = Instant.now()
        val started = newStreams.select(live, channelsDao.seenStreams(live.map { it.login.lowercase() }), now)

        // marked before sending: a crash halfway through loses the rest of one round rather than repeating it
        channelsDao.markLive(live, now)

        if (started.isEmpty())
            return

        val streams = started.associateBy { it.login.lowercase() }
        val subscribers = userChannelsDao.subscribers(streams.keys)

        if (subscribers.isEmpty())
            return

        log.info { "went live: ${streams.keys.joinToString()}, notifying ${subscribers.size} subscription(s)" }

        // checked once per stream, not once per subscriber
        val withThumbnail = started.filterTo(HashSet()) { hasThumbnail(it) }

        subscribers.forEach { subscriber ->
            // the streams are marked already, so one subscriber failing must not cost the rest their message
            runCatchingPreservingCancellation { streams[subscriber.channel]?.let { notify(subscriber, it, it in withThumbnail) } }
                .onFailure { log.error(it) { "notification to ${subscriber.userId} failed" } }

            delay(SEND_INTERVAL)
        }
    }

    // twitch makes the first thumbnail of a stream a few minutes in, usually after the stream is noticed
    private fun hasThumbnail(stream: StreamInfo): Boolean {
        val request =
            HttpRequest.newBuilder(URI(stream.thumbnailUrl))
                .method("HEAD", HttpRequest.BodyPublishers.noBody())
                .timeout(THUMBNAIL_CHECK_TIMEOUT)
                .build()

        return runCatchingPreservingCancellation { http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == 200 }
            .getOrDefault(false)
    }

    private suspend fun notify(subscriber: Subscriber, stream: StreamInfo, hasThumbnail: Boolean) {
        val caption = stream.liveNotificationCaption(subscriber.languageCode)
        val markup = ChannelMenu(dependencies, subscriber.userId, subscriber.languageCode).notificationMarkup(subscriber.channel, notify = true)

        val photo =
            SendPhoto.builder()
                .chatId(subscriber.userId)
                .photo(InputFile(stream.thumbnailUrl))
                .caption(caption)
                .parseMode(ParseMode.HTML)
                .replyMarkup(markup)
                .build()

        // without a thumbnail the channel link's preview stands in for it
        val text =
            SendMessage.builder()
                .chatId(subscriber.userId)
                .text(caption)
                .parseMode(ParseMode.HTML)
                .linkPreviewOptions(LinkPreviewOptions.builder().urlField("https://www.twitch.tv/${stream.login}").preferLargeMedia(true).build())
                .replyMarkup(markup)
                .build()

        // a photo telegram cannot fetch after all is sent as text
        if (!hasThumbnail || send(subscriber) { sender.execute(photo) } == false)
            send(subscriber) { sender.execute(text) }
    }

    /**
     * Runs [request], waiting out telegram's flood limit and retrying when the network fails. True when it
     * went through, false when telegram rejected it, null when there is no point trying anything else for
     * this user. A request that timed out may have gone through, so a retry can repeat a notification: the
     * stream is already marked as seen, and giving up would lose it for good.
     */
    private suspend fun send(subscriber: Subscriber, request: () -> Unit): Boolean? {
        repeat(MAX_SEND_ATTEMPTS) { attempt ->
            try {
                request()
                return true
            } catch (e: CancellationException) {
                throw e
            } catch (e: TelegramApiRequestException) {
                when {
                    e.errorCode == 429 -> {
                        val retryAfter = e.parameters?.retryAfter?.seconds ?: 1.seconds
                        log.warn { "flood limit, retrying in $retryAfter" }
                        delay(retryAfter.coerceAtMost(MAX_RETRY_AFTER))
                    }

                    isUnreachable(e) -> {
                        log.info { "private chat of ${subscriber.userId} is closed: ${e.apiResponse}" }
                        usersDao.setPrivateChatOpen(subscriber.userId, false)
                        return null
                    }

                    else -> {
                        log.warn { "notification to ${subscriber.userId} rejected: ${e.apiResponse}" }
                        return false
                    }
                }
            } catch (e: Exception) {
                // the client wraps what okhttp throws, so a network failure is the cause
                if (e.cause !is IOException || attempt == MAX_SEND_ATTEMPTS - 1) {
                    log.error(e) { "notification to ${subscriber.userId} failed" }
                    return null
                }

                log.warn { "notification to ${subscriber.userId} failed, retrying in $NETWORK_RETRY_DELAY: ${e.cause}" }
                delay(NETWORK_RETRY_DELAY)
            }
        }

        return null
    }

    // blocked, deleted, or never started the bot: nothing to send until the user writes again
    private fun isUnreachable(e: TelegramApiRequestException) =
        e.errorCode == 403 || e.apiResponse?.contains("chat not found", ignoreCase = true) == true
}
