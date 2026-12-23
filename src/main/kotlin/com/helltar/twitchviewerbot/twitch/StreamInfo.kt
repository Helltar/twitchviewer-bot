package com.helltar.twitchviewerbot.twitch

import java.time.Instant

/** A live stream as Twitch describes it. The texts are raw: whoever puts them into HTML escapes them. */
data class StreamInfo(
    val id: String,
    val login: String,
    val username: String,
    val title: String,
    val viewerCount: Int,
    val gameName: String,
    val thumbnailUrl: String,
    val startedAt: Instant
)
