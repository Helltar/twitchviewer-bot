package com.helltar.twitchviewerbot.commands.twitch.menu

import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow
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
    fun `a channel no login can be is refused`() =
        listOf("\"><b>x</b>", "../emiru", "a".repeat(26)).forEach { assertNull(MenuCallback.parse("ch 42 0 0 $it -"), it) }

    @Test
    fun `the owner of a menu is read off its buttons`() {
        fun markup(vararg data: String) =
            InlineKeyboardMarkup(data.map { InlineKeyboardRow(InlineKeyboardButton.builder().text("x").callbackData(it).build()) })

        assertEquals(42, MenuCallback.ownerOf(markup(MenuCallback(MenuAction.CLOSE, ownerId = 42).serialize())))
        assertNull(MenuCallback.ownerOf(markup("something else")))
        assertNull(MenuCallback.ownerOf(null))
    }

    @Test
    fun `missing fields take their defaults`() =
        assertEquals(MenuCallback(MenuAction.BACK, ownerId = 42), MenuCallback.parse("bk 42"))
}
