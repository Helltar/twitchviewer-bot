package com.helltar.twitchviewerbot.bot

import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException
import tools.jackson.databind.json.JsonMapper
import kotlin.test.*

class TolerantGetUpdatesTest {

    private companion object {
        // an expandable quote as bot api 10.5 sends it; the library of 10.4 fails on it for want of `text`
        const val UNREADABLE = """"rich_message":{"blocks":[{"type":"expandable_blockquote","blocks":[]}]}"""
        const val CHAT = """{"id":5,"type":"private","first_name":"A"}"""
        const val USER = """{"id":5,"is_bot":false,"first_name":"A"}"""
        const val BOT = """{"id":9,"is_bot":true,"first_name":"B"}"""
    }

    private fun message(id: Int, content: String) =
        """{"update_id":$id,"message":{"message_id":$id,"date":1,"chat":$CHAT,"from":$USER,$content}}"""

    private fun batch(vararg updates: String) =
        """{"ok":true,"result":[${updates.joinToString(",")}]}"""

    @Test
    fun `an unreadable update does not take the others with it, and the offset moves past it`() {
        val inReply = """"text":"/clip","reply_to_message":{"message_id":9,"date":1,"chat":$CHAT,"from":$BOT,$UNREADABLE}"""

        val blocked =
            """{"update_id":4,"my_chat_member":{"chat":$CHAT,"date":1,"from":$USER,
               "old_chat_member":{"status":"member","user":$BOT},"new_chat_member":{"status":"kicked","until_date":0,"user":$BOT}}}"""

        val pressed =
            """{"update_id":5,"callback_query":{"id":"1","from":$USER,"chat_instance":"1","data":"m 5",
               "message":{"message_id":7,"date":1,"chat":$CHAT,"text":"menu"}}}"""

        val updates = TolerantGetUpdates(0).deserializeResponse(batch(message(1, """"text":"/start""""), message(2, UNREADABLE), message(3, inReply), blocked, pressed))

        assertEquals(listOf(1, 2, 3, 4, 5), updates.map { it.updateId }, "the next offset is taken from the last id")
        assertEquals("/start", updates[0].message.text)
        assertFalse(updates[1].hasMessage() || updates[2].hasMessage())
        assertEquals("kicked", updates[3].myChatMember.newChatMember.status)
        assertEquals("m 5", updates[4].callbackQuery.data)
    }

    @Test
    fun `an error of telegram is still an error`() {
        assertFailsWith<TelegramApiRequestException> {
            TolerantGetUpdates(0).deserializeResponse("""{"ok":false,"error_code":409,"description":"Conflict"}""")
        }
    }

    @Test
    fun `the request asks for everything the handler takes, after the last update`() {
        val request = JsonMapper().readTree(JsonMapper().writeValueAsString(TolerantGetUpdates(41)))

        assertEquals(42, request.path("offset").asInt())
        assertEquals(50, request.path("timeout").asInt())
        assertEquals(listOf("message", "callback_query", "my_chat_member"), List(3) { request.path("allowed_updates").path(it).asString() })
    }
}
