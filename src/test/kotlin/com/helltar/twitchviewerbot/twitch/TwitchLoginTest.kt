package com.helltar.twitchviewerbot.twitch

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TwitchLoginTest {

    @Test
    fun `letters, digits and underscores after the first character make a login`() =
        listOf("ab", "Emiru", "7tv", "foo_bar_", "a".repeat(25)).forEach { assertTrue(TwitchLogin.isValid(it), it) }

    // one of these in a request makes twitch refuse the whole of it
    @Test
    fun `a leading underscore, other characters and wrong lengths do not`() =
        listOf("", "a", "_foo", "foo-bar", "foo bar", "канал", "a".repeat(26)).forEach { assertFalse(TwitchLogin.isValid(it), it) }
}
