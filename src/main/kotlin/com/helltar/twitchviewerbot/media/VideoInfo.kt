package com.helltar.twitchviewerbot.media

/** What ffprobe says of a clip; audio has only a duration. */
data class VideoInfo(
    val width: Int? = null,
    val height: Int? = null,
    val durationSec: Int? = null
)
