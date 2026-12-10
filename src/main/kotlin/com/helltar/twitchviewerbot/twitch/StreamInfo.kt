package com.helltar.twitchviewerbot.twitch

import java.time.Instant

data class StreamInfo(
    val id: String,
    val login: String,
    val username: String,
    val title: String,
    val viewerCount: Int,
    val gameName: String,
    val thumbnailUrl: String,
    val uptime: String,
    val startedAt: Instant
)
