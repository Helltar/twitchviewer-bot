package com.helltar.twitchviewerbot.notifications

import com.helltar.twitchviewerbot.twitch.StreamInfo
import java.time.Duration
import java.time.Instant

/** The stream last seen live on a channel, and when. */
data class SeenStream(val streamId: String, val lastSeenLiveAt: Instant)

/**
 * Decides which live streams are worth a notification. A stream is new when its id differs from the one last
 * seen on the channel, but it is announced only when it also
 * - started within [maxAge], so a bot that was down for a while does not announce streams long under way,
 *   and neither does turning notifications on for a channel live for longer than that;
 * - follows a break longer than [reconnectGrace]: a streamer whose connection drops comes back with a new
 *   stream id, and that is still the same broadcast to the viewer.
 */
class NewStreams(
    private val maxAge: Duration = Duration.ofMinutes(15),
    private val reconnectGrace: Duration = Duration.ofMinutes(10)
) {

    fun select(live: List<StreamInfo>, seen: Map<String, SeenStream>, now: Instant): List<StreamInfo> =
        live.filter { stream ->
            val previous = seen[stream.login.lowercase()]

            when {
                previous?.streamId == stream.id -> false
                stream.startedAt < now - maxAge -> false
                previous != null && previous.lastSeenLiveAt >= now - reconnectGrace -> false
                else -> true
            }
        }
}
