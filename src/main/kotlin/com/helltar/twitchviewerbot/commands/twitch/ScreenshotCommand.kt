package com.helltar.twitchviewerbot.commands.twitch

import com.annimon.tgbotsmodule.commands.context.MessageContext
import com.helltar.twitchviewerbot.Localization
import com.helltar.twitchviewerbot.bot.BotContext
import com.helltar.twitchviewerbot.commands.TwitchCommand
import com.helltar.twitchviewerbot.twitch.StreamInfo
import com.helltar.twitchviewerbot.twitch.Thumbnails
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.telegram.telegrambots.meta.api.methods.ParseMode
import org.telegram.telegrambots.meta.api.objects.media.InputMediaPhoto

class ScreenshotCommand(botContext: BotContext<MessageContext>) : TwitchCommand(botContext) {

    private companion object {
        const val MAX_ALBUM_SIZE = 10

        // an album is in memory from its first picture to the end of the upload, and the recordings need that too
        val albums = Semaphore(3)
    }

    private class Screenshot(val stream: StreamInfo, val image: ByteArray)

    override suspend fun run() {
        val selection = selectChannels(Localization.SCREENSHOT_COMMAND_INFO) ?: return
        fetchAndSendScreenshots(selection.channels, selection.named)
    }

    suspend fun fetchAndSendScreenshots(channels: List<String>, named: Set<String> = emptySet()) {
        val tempMessageId = replyToMessage(localizedString(Localization.WAIT_CHECK_ONLINE))

        try {
            val failed =
                fetchLiveStreams(channels, named)
                    .chunked(MAX_ALBUM_SIZE)
                    .flatMap { albums.withPermit { sendScreenshots(it) } }

            if (failed.isNotEmpty())
                replyToMessage(localizedString(Localization.SCREENSHOT_FAIL).format(channelLinks(failed)))
        } finally {
            tempMessageId?.let { deleteMessageAsync(it) }
        }
    }

    /**
     * Sends the screenshots of [streams] as one message and returns the streams that are not in it. The
     * pictures are uploaded: given their addresses, telegram fetches them itself, which fails now and then
     * for no fault of theirs, and one failing takes the whole album down.
     */
    private suspend fun sendScreenshots(streams: List<StreamInfo>): List<StreamInfo> {
        val screenshots =
            coroutineScope {
                streams
                    .map { stream -> async { Thumbnails.download(stream.thumbnailUrl)?.let { Screenshot(stream, it) } } }
                    .awaitAll()
                    .filterNotNull()
            }

        val sent =
            when (screenshots.size) {
                0 -> false
                1 -> screenshots.single().let { replyToMessageWithPhoto(it.image, it.filename(), createHtmlCaption(it.stream)) }
                else -> replyToMessageWithMediaGroup(screenshots.map { buildMediaPhoto(it) })
            }

        return if (sent) streams - screenshots.map { it.stream }.toSet() else streams
    }

    // the names tell the files of one album apart
    private fun Screenshot.filename() =
        "${stream.login}.jpg"

    private fun buildMediaPhoto(screenshot: Screenshot): InputMediaPhoto =
        InputMediaPhoto.builder()
            .media(screenshot.image.inputStream(), screenshot.filename())
            .caption(createHtmlCaption(screenshot.stream))
            .parseMode(ParseMode.HTML)
            .build()
}
