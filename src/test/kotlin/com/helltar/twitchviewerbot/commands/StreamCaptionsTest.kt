package com.helltar.twitchviewerbot.commands

import com.helltar.twitchviewerbot.twitch.StreamInfo
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class StreamCaptionsTest {

    private val link = """<b><a href="https://www.twitch.tv/emiru">Emiru</a></b>"""

    private fun stream(title: String, game: String = "Just Chatting") =
        StreamInfo("1", "emiru", "Emiru", title, 10, game, "", Instant.EPOCH)

    @Test
    fun `the notification puts a blank line between each part`() =
        assertEquals("🔴 $link is live\n\nhello\n\n#Emiru, #Just_Chatting", stream("hello").liveNotificationCaption("en"))

    @Test
    fun `a notification without a title has no empty line for it`() =
        assertEquals("🔴 $link is live\n\n#Emiru", stream("", game = "").liveNotificationCaption("en"))

    @Test
    fun `a caption without a title has no dangling dash`() =
        assertEquals(link, stream(" ").htmlCaption("en").substringBefore("\n"))

    @Test
    fun `a caption with a title keeps it after the dash`() =
        assertEquals("$link - hello", stream("hello").htmlCaption("en").substringBefore("\n"))

    @Test
    fun `the uptime is what it is when the caption is made`() =
        assertContains(stream("hello").htmlCaption("en", now = Instant.EPOCH.plusSeconds(3 * 3600 + 5 * 60)), "03:05")

    @Test
    fun `a title and a name cannot break the markup`() {
        val stream = stream("<b>&", game = "").copy(username = "a<b")

        assertContains(stream.htmlCaption("en"), """emiru">a&lt;b</a></b> - &lt;b&gt;&amp;""")
        assertContains(stream.liveNotificationCaption("en"), "\n\n&lt;b&gt;&amp;\n\n#a&lt;b")
    }
}
