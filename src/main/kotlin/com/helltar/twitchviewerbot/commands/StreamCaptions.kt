package com.helltar.twitchviewerbot.commands

import com.helltar.twitchviewerbot.Localization
import com.helltar.twitchviewerbot.Localization.localizedString
import com.helltar.twitchviewerbot.text.escapeHtml
import com.helltar.twitchviewerbot.text.toHashTag
import com.helltar.twitchviewerbot.text.toTwitchHtmlLink
import com.helltar.twitchviewerbot.twitch.StreamInfo
import java.time.Duration
import java.time.Instant
import java.util.Locale

/** The caption under a screenshot or a clip: the channel, the title, viewers, uptime at [now] and tags. */
fun StreamInfo.htmlCaption(languageCode: String?, now: Instant = Instant.now()): String {
    val link = login.toTwitchHtmlLink(username)
    val heading = (if (title.isBlank()) link else "$link - ${title.escapeHtml()}") + "\n\n"
    val viewers = localizedString(Localization.STREAM_VIEWERS, languageCode).format(viewerCount) + "\n"
    val uptime = Duration.between(startedAt, now).formatUptime()
    val live = localizedString(Localization.STREAM_UPTIME, languageCode).format(uptime) + "\n\n"

    return "$heading$viewers$live${hashTags()}"
}

/** The caption of a "went live" notification; viewers and uptime say nothing a minute into a stream. */
fun StreamInfo.liveNotificationCaption(languageCode: String?): String =
    listOf(
        localizedString(Localization.NOTIFY_WENT_LIVE, languageCode).format(login.toTwitchHtmlLink(username)),
        title.escapeHtml(),
        hashTags()
    )
        .filter { it.isNotBlank() } // twitch leaves the title empty when the streamer never set one
        .joinToString("\n\n")

private fun StreamInfo.hashTags(): String {
    val categoryTag = if (gameName.isNotEmpty()) ", #${gameName.toHashTag()}" else ""
    return "#${username.escapeHtml()}$categoryTag"
}

private fun Duration.formatUptime() =
    String.format(Locale.ROOT, "%02d:%02d", toHours(), toMinutesPart())
