package com.helltar.twitchviewerbot.commands

import com.helltar.twitchviewerbot.Localization
import com.helltar.twitchviewerbot.Localization.localizedString
import com.helltar.twitchviewerbot.text.toHashTag
import com.helltar.twitchviewerbot.text.toTwitchHtmlLink
import com.helltar.twitchviewerbot.twitch.StreamInfo

/** The caption under a screenshot or a clip: the channel, the title, viewers, uptime and tags. */
fun StreamInfo.htmlCaption(languageCode: String?): String {
    val heading = "${login.toTwitchHtmlLink(username)} - $title\n\n"
    val viewers = localizedString(Localization.STREAM_VIEWERS, languageCode).format(viewerCount) + "\n"
    val live = localizedString(Localization.STREAM_UPTIME, languageCode).format(uptime) + "\n\n"

    return "$heading$viewers$live${hashTags()}"
}

/** The caption of a "went live" notification; viewers and uptime say nothing a minute into a stream. */
fun StreamInfo.liveNotificationCaption(languageCode: String?): String =
    localizedString(Localization.NOTIFY_WENT_LIVE, languageCode).format(login.toTwitchHtmlLink(username), title) +
            "\n\n${hashTags()}"

private fun StreamInfo.hashTags(): String {
    val categoryTag = if (gameName.isNotEmpty()) ", #${gameName.toHashTag()}" else ""
    return "#$username$categoryTag"
}
