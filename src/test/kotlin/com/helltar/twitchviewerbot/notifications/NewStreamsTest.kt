package com.helltar.twitchviewerbot.notifications

import com.helltar.twitchviewerbot.twitch.StreamInfo
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class NewStreamsTest {

    private val now = Instant.parse("2026-12-10T20:00:00Z")
    private val newStreams = NewStreams(maxAge = Duration.ofMinutes(15), reconnectGrace = Duration.ofMinutes(10))

    private fun stream(login: String, id: String, startedMinutesAgo: Long = 1) =
        StreamInfo(id, login, login, "title", 0, "", "", "00:01", now.minus(Duration.ofMinutes(startedMinutesAgo)))

    private fun seen(id: String, minutesAgo: Long) =
        SeenStream(id, now.minus(Duration.ofMinutes(minutesAgo)))

    private fun selected(live: List<StreamInfo>, seen: Map<String, SeenStream> = emptyMap()) =
        newStreams.select(live, seen, now).map { it.login }

    @Test
    fun `a fresh stream on a channel never seen is announced`() =
        assertEquals(listOf("emiru"), selected(listOf(stream("emiru", "1"))))

    @Test
    fun `the stream already seen is not announced again`() =
        assertEquals(emptyList(), selected(listOf(stream("emiru", "1")), mapOf("emiru" to seen("1", 1))))

    @Test
    fun `a new stream after a long break is announced`() =
        assertEquals(listOf("emiru"), selected(listOf(stream("emiru", "2")), mapOf("emiru" to seen("1", 60 * 20))))

    @Test
    fun `a new stream id right after the last one is a reconnect`() =
        assertEquals(emptyList(), selected(listOf(stream("emiru", "2")), mapOf("emiru" to seen("1", 3))))

    @Test
    fun `a stream long under way is not announced`() =
        assertEquals(emptyList(), selected(listOf(stream("emiru", "1", startedMinutesAgo = 90))))

    @Test
    fun `channels are matched case-insensitively`() =
        assertEquals(emptyList(), selected(listOf(stream("Emiru", "1")), mapOf("emiru" to seen("1", 1))))

    @Test
    fun `each channel is decided on its own`() =
        assertEquals(
            listOf("b"),
            selected(
                listOf(stream("a", "1"), stream("b", "2"), stream("c", "3", startedMinutesAgo = 30)),
                mapOf("a" to seen("1", 1))
            )
        )
}
