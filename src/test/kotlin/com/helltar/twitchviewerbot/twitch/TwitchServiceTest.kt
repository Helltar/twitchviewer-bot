package com.helltar.twitchviewerbot.twitch

import com.helltar.twitchviewerbot.TwitchConfig
import kotlin.test.Test
import kotlin.test.assertEquals

class TwitchServiceTest {

    // with these credentials a request could only fail, so an empty answer means none was made
    private val service = TwitchService(TwitchConfig("none", "none"))

    @Test
    fun `malformed logins never reach twitch, where one fails the whole request`() {
        assertEquals(emptyList(), service.fetchActiveStreams(listOf("_foo", "a", "foo-bar")))
        assertEquals(emptyList(), service.fetchUsersByLogins(listOf("_foo", "a", "foo-bar")))
    }
}
