package com.helltar.twitchviewerbot.commands.twitch

import com.annimon.tgbotsmodule.commands.context.MessageContext
import com.helltar.twitchviewerbot.Localization
import com.helltar.twitchviewerbot.bot.BotContext
import com.helltar.twitchviewerbot.commands.TwitchCommand
import com.helltar.twitchviewerbot.coroutines.runCatchingPreservingCancellation
import com.helltar.twitchviewerbot.database.dao.usersDao
import com.helltar.twitchviewerbot.media.ClipFormat
import com.helltar.twitchviewerbot.media.ClipRecorder
import com.helltar.twitchviewerbot.media.ClipSlots
import com.helltar.twitchviewerbot.media.Recording
import com.helltar.twitchviewerbot.twitch.StreamInfo
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.time.Duration.Companion.seconds

class ClipCommand(
    botContext: BotContext<MessageContext>,
    private val format: ClipFormat = ClipFormat.VIDEO
) : TwitchCommand(botContext) {

    private companion object {
        // changes this close together share one status edit: a clip finishing and the next one taking its slot,
        // or a whole batch finishing at once
        val STATUS_EDIT_DELAY = 1.seconds

        val CLIP_NAME_TIMESTAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm")
        val log = KotlinLogging.logger {}
    }

    private val recorder = ClipRecorder(format)

    override suspend fun run() {
        val selection = selectChannels(Localization.CLIP_COMMAND_INFO) ?: return
        fetchAndSendClips(selection.channels, selection.named)
    }

    suspend fun fetchAndSendClips(channels: List<String>, named: Set<String> = emptySet()) {
        val durationSec = usersDao.clipDuration(userId).toLong()
        val clips = ClipSlots.forUser(userId).lookup { claimLive(channels, named) }

        if (clips.isEmpty())
            return

        try {
            recordClips(clips, durationSec)
        } finally {
            // a clip cancelled before its coroutine ever ran never reached its own close
            clips.forEach { (_, ticket) -> ticket.close() }
        }
    }

    // the streams to record, each with its place in the queue. empty when there are none, and the user knows why
    private fun claimLive(channels: List<String>, named: Set<String>): List<Pair<StreamInfo, ClipSlots.Ticket>> {
        val streams = fetchLiveStreams(channels, named)

        if (streams.isEmpty())
            return emptyList()

        val tickets =
            ClipSlots.forUser(userId).claim(streams.map { slotKey(it) })
                ?: run {
                    replyToMessage(localizedString(Localization.CLIP_QUEUE_FULL).format(ClipSlots.MAX_PENDING))
                    return emptyList()
                }

        if (tickets.isEmpty())
            replyToMessage(localizedString(Localization.CLIP_ALREADY_QUEUED).format(channelLinks(streams)))

        return streams.mapNotNull { stream -> tickets[slotKey(stream)]?.let { stream to it } }
    }

    suspend fun clip(channel: String) =
        fetchAndSendClips(listOf(channel), setOf(channel))

    private suspend fun recordClips(clips: List<Pair<StreamInfo, ClipSlots.Ticket>>, durationSec: Long) = coroutineScope {
        // the clips that find a free slot start right away, the rest wait behind this or another request
        val (recording, waiting) = clips.partition { (_, ticket) -> ticket.tryTakeSlot() }
        val status = ClipStatus(recording.map { it.first }, waiting.map { it.first }, durationSec)
        val statusText = status.text.value

        // null when telegram did not take the message: the clips record all the same, only without a status
        val statusMessageId = replyToMessage(statusText)
        val statusUpdates = statusMessageId?.let { launch { showStatusUpdates(it, statusText, status) } }

        val jobs =
            clips.map { (stream, ticket) ->
                launch {
                    try {
                        val current =
                            if (ticket.hasSlot)
                                stream
                            else {
                                ticket.awaitSlot()
                                status.started(stream)
                                refreshed(stream)
                            }

                        if (current != null)
                            recordAndSendClip(current, durationSec)
                    } finally {
                        status.finished(stream)
                        ticket.close()
                    }
                }
            }

        try {
            jobs.joinAll()
        } finally {
            statusUpdates?.cancel()
            statusMessageId?.let { deleteMessageAsync(it) }
        }
    }

    // a clip can wait in the queue for many minutes: by its turn the title and the viewers have changed, or
    // the stream is over, which is said and gives null. when twitch cannot be asked the recording just tries
    private fun refreshed(stream: StreamInfo): StreamInfo? {
        val live =
            runCatchingPreservingCancellation { twitchService.fetchActiveStreams(listOf(stream.login)) }
                .getOrElse { return stream }

        if (live.isEmpty())
            replyToMessage(localizedString(Localization.NOT_LIVE).format(channelLinks(listOf(stream))))

        return live.firstOrNull()
    }

    private suspend fun showStatusUpdates(messageId: Int, initialText: String, status: ClipStatus) {
        var shown = initialText

        status.text.collect {
            delay(STATUS_EDIT_DELAY)

            val text = status.text.value

            if (text != shown) {
                editMessage(messageId, text)
                shown = text
            }
        }
    }

    /** What the status message of one request shows: its clips recording now and those waiting for a slot. */
    private inner class ClipStatus(recording: List<StreamInfo>, waiting: List<StreamInfo>, private val durationSec: Long) {

        private val lock = Any()
        private val recording = recording.toMutableList() // guarded by lock
        private val waiting = waiting.toMutableList() // guarded by lock

        val text = MutableStateFlow(render())

        fun started(stream: StreamInfo) {
            synchronized(lock) {
                waiting.remove(stream)
                recording.add(stream)
                text.value = render()
            }
        }

        fun finished(stream: StreamInfo) {
            synchronized(lock) {
                recording.remove(stream)
                waiting.remove(stream)

                // the last one leaves nothing to show, and the message is deleted right after
                if (recording.isNotEmpty() || waiting.isNotEmpty())
                    text.value = render()
            }
        }

        private fun render(): String =
            buildList {
                if (recording.isNotEmpty())
                    add(localizedString(startMessageKey()).format(channelLinks(recording), durationSec))

                if (waiting.isNotEmpty())
                    add(localizedString(Localization.CLIP_QUEUED).format(channelLinks(waiting)))
            }.joinToString("\n")
    }

    // one clip failing is reported and leaves the others of the request alone
    private suspend fun recordAndSendClip(stream: StreamInfo, durationSec: Long) {
        log.info { "recording ${durationSec}s ${format.name.lowercase()} clip of ${stream.login} for user-$userId" }

        val sent =
            runCatchingPreservingCancellation {
                recorder.record(stream.login, durationSec) { recording ->
                    // canceled while a process was ending by itself: nothing is sent any more
                    currentCoroutineContext().ensureActive()

                    when (recording) {
                        is Recording.Clip -> sendClip(recording, stream, durationSec)
                        Recording.Failed -> false

                        Recording.TooLarge -> {
                            replyToMessage(localizedString(Localization.CLIP_TOO_LARGE).format(channelLinks(listOf(stream))))
                            true // answered
                        }
                    }
                }
            }.getOrElse {
                log.error(it) { "error processing clip of ${stream.login} for user-$userId" }
                false
            }

        if (!sent)
            replyToMessage(localizedString(Localization.GET_CLIP_FAIL).format(channelLinks(listOf(stream))))
    }

    private fun startMessageKey(): String =
        when (format) {
            ClipFormat.VIDEO -> Localization.START_GET_CLIP
            ClipFormat.AUDIO -> Localization.START_GET_AUDIO_CLIP
        }

    private fun sendClip(clip: Recording.Clip, stream: StreamInfo, durationSec: Long): Boolean {
        val displayName = clipDisplayName(stream.login)

        var caption = createHtmlCaption(stream)

        if (clip.trimmedToSec != null)
            caption += "\n\n" + localizedString(Localization.CLIP_TRIMMED).format(clip.trimmedToSec)

        return when (format) {
            ClipFormat.VIDEO -> replyToMessageWithVideo(clip.file, displayName, caption, clip.videoInfo)
            ClipFormat.AUDIO ->
                replyToMessageWithAudio(
                    clip.file, displayName, stream.login, caption,
                    durationSec = clip.videoInfo?.durationSec ?: (clip.trimmedToSec ?: durationSec).toInt()
                )
        }
    }

    // video and audio of one channel are separate clips, both may be queued at once
    private fun slotKey(stream: StreamInfo) =
        "${format.name.lowercase()}:${stream.login.lowercase()}"

    private fun clipDisplayName(channelLogin: String): String =
        "${channelLogin}_${LocalDateTime.now().format(CLIP_NAME_TIMESTAMP)}.${format.fileExtension}"
}
