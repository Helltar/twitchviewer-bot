package com.helltar.twitchviewerbot.media

import com.helltar.twitchviewerbot.media.ClipProcesses.ffmpegExtractAudio
import com.helltar.twitchviewerbot.media.ClipProcesses.ffmpegPrepareClip
import com.helltar.twitchviewerbot.media.ClipProcesses.kill
import com.helltar.twitchviewerbot.media.ClipProcesses.probeVideoInfo
import com.helltar.twitchviewerbot.media.ClipProcesses.startStreamlinkProcess
import com.helltar.twitchviewerbot.text.plusUUID
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.File
import java.util.concurrent.TimeUnit

/** What became of a recording. */
sealed interface Recording {

    /** A clip small enough to upload; [trimmedToSec] is its length when it had to be cut for that. */
    data class Clip(val file: File, val videoInfo: VideoInfo?, val trimmedToSec: Long?) : Recording

    data object Failed : Recording

    /** Over the upload limit even after trimming. */
    data object TooLarge : Recording
}

/** Records a live channel into a file Telegram accepts: streamlink, then ffmpeg, then a shorter cut if it is too big. */
class ClipRecorder(private val format: ClipFormat) {

    internal companion object {

        // Bot API rejects uploads over 50 MB; decimal megabytes to stay under the limit regardless of how Telegram counts
        const val MAX_UPLOAD_SIZE_BYTES = 50_000_000L

        // stream copy keeps the source bitrate, so size scales ~linearly with duration;
        // the margin absorbs container overhead and the cut landing past the requested timestamp
        private const val TRIM_SAFETY_FACTOR = 0.95

        // extra wall-clock headroom over the clip duration before the process is treated as hung and killed,
        // covering stream resolution, playlist fetching and initial buffering
        private const val STREAMLINK_TIMEOUT_HEADROOM_SEC = 30L

        private const val MAX_LOGGED_OUTPUT = 1000

        private val log = KotlinLogging.logger {}

        /** How long a cut of a clip of [sizeBytes] and [durationSec] can be to fit the upload limit. */
        fun durationWithinLimit(durationSec: Long, sizeBytes: Long): Long =
            (durationSec * TRIM_SAFETY_FACTOR * MAX_UPLOAD_SIZE_BYTES / sizeBytes).toLong().coerceAtLeast(1)
    }

    /** Records [durationSec] of [channel] and hands the outcome to [use]; the files are gone when it returns. */
    suspend fun <T> record(channel: String, durationSec: Long, use: suspend (Recording) -> T): T {
        val tempName = channel.plusUUID()
        val source = tempFile("streamlink", tempName, "ts")
        val out = tempFile("out", tempName, format.fileExtension)
        val streamlinkLog = tempFile("streamlink", tempName, "log")

        try {
            return use(recordTo(source, out, streamlinkLog, channel, durationSec))
        } finally {
            streamlinkLog.delete()
            out.delete()
            source.delete()
        }
    }

    private suspend fun recordTo(source: File, out: File, streamlinkLog: File, channel: String, durationSec: Long): Recording {
        // how streamlink ended does not matter: what it wrote before failing or being killed is still a clip
        val streamlink = startStreamlinkProcess(channel, source.path, durationSec, format.streamlinkQuality, streamlinkLog)
        streamlink.succeedsWithin(durationSec + STREAMLINK_TIMEOUT_HEADROOM_SEC)

        // a change at twitch breaks streamlink now and then, and only its own words tell that
        fun failed(): Recording {
            log.warn {
                val said = streamlinkLog.takeIf { it.exists() }?.readText()?.trim()?.takeLast(MAX_LOGGED_OUTPUT)
                "no clip of $channel from ${source.length()} bytes recorded, streamlink exited with ${streamlink.exitValue()}: $said"
            }

            return Recording.Failed
        }

        if (!cut(source, out, durationSec, timeoutSec = durationSec))
            return failed()

        val trimmedToSec =
            if (out.length() > MAX_UPLOAD_SIZE_BYTES)
                trimToUploadLimit(source, out, durationSec) ?: return failed()
            else
                null

        if (out.length() > MAX_UPLOAD_SIZE_BYTES) {
            log.warn { "clip of $channel exceeds the upload limit even after trimming" }
            return Recording.TooLarge
        }

        return Recording.Clip(out, probe(out), trimmedToSec)
    }

    // null when the shorter cut could not be made
    private suspend fun trimToUploadLimit(source: File, out: File, durationSec: Long): Long? {
        val sizeBytes = out.length()

        // the recording can come out shorter than requested (stream lag, late start), so size the cut off the real duration
        val actualDurationSec = probe(out)?.durationSec?.toLong() ?: durationSec
        val trimmedToSec = durationWithinLimit(actualDurationSec, sizeBytes)

        log.info { "clip is $sizeBytes bytes, re-cutting from $actualDurationSec to $trimmedToSec s to fit the upload limit" }

        out.delete()

        return trimmedToSec.takeIf { cut(source, out, trimmedToSec, timeoutSec = durationSec) }
    }

    private suspend fun cut(source: File, out: File, durationSec: Long, timeoutSec: Long): Boolean {
        val process =
            when (format) {
                ClipFormat.VIDEO -> ffmpegPrepareClip(source.path, out.path, durationSec)
                ClipFormat.AUDIO -> ffmpegExtractAudio(source.path, out.path, durationSec)
            }

        return process.succeedsWithin(timeoutSec) && out.length() > 0
    }

    private suspend fun probe(file: File): VideoInfo? =
        runInterruptible(Dispatchers.IO) { probeVideoInfo(file.path) }

    // the process never outlives the call: it is killed when the time is up and when the recording is canceled
    private suspend fun Process.succeedsWithin(timeoutSec: Long): Boolean =
        try {
            runInterruptible(Dispatchers.IO) { waitFor(timeoutSec, TimeUnit.SECONDS) } && exitValue() == 0
        } finally {
            kill()
        }

    private fun tempFile(prefix: String, name: String, extension: String): File =
        ClipTempStorage.clipsDir.resolve("${prefix}_$name.$extension").toFile()
}
