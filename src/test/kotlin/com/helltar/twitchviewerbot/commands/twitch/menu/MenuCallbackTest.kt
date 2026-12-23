package com.helltar.twitchviewerbot.commands.twitch.menu

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MenuCallbackTest {

    @Test
    fun `every action survives the round trip`() =
        MenuAction.entries.forEach { action ->
            val full = MenuCallback(action, ownerId = 42, page = 3, live = true, channel = "emiru", value = 120)
            val bare = MenuCallback(action, ownerId = 42)

            assertEquals(full, MenuCallback.parse(full.serialize()))
            assertEquals(bare, MenuCallback.parse(bare.serialize()))
        }

    @Test
    fun `the longest callback fits telegram's 64 bytes`() {
        // telegram ids have at most 52 significant bits, twitch logins at most 25 characters
        val longest = MenuCallback(MenuAction.NOTIFY, ownerId = (1L shl 52) - 1, page = 99, live = true, channel = "a".repeat(25), value = 120)
        assertTrue(longest.serialize().toByteArray().size <= 64)
    }

    @Test
    fun `data that is not a callback is refused`() =
        listOf("", "zz 42 0 0 - -", "ch", "ch owner 0 0 - -").forEach { assertNull(MenuCallback.parse(it), it) }

    @Test
    fun `missing fields take their defaults`() =
        assertEquals(MenuCallback(MenuAction.BACK, ownerId = 42), MenuCallback.parse("bk 42"))
}
