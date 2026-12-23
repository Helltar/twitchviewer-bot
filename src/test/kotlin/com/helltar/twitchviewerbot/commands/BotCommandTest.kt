package com.helltar.twitchviewerbot.commands

import com.annimon.tgbotsmodule.commands.context.MessageContext
import com.annimon.tgbotsmodule.services.CommonAbsSender
import org.telegram.telegrambots.meta.api.methods.botapimethods.BotApiMethod
import org.telegram.telegrambots.meta.api.methods.send.SendMediaGroup
import org.telegram.telegrambots.meta.api.methods.send.SendVideo
import org.telegram.telegrambots.meta.api.objects.Update
import org.telegram.telegrambots.meta.api.objects.chat.Chat
import org.telegram.telegrambots.meta.api.objects.media.InputMediaPhoto
import org.telegram.telegrambots.meta.api.objects.message.Message
import org.telegram.telegrambots.meta.exceptions.TelegramApiException
import java.io.File
import java.io.Serializable
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull

class BotCommandTest {

    private object RefusingSender : CommonAbsSender("1:token") {
        override fun <T : Serializable, M : BotApiMethod<T>> execute(method: M): T = refuse()
        override fun execute(method: SendMediaGroup): List<Message> = refuse()
        override fun execute(method: SendVideo): Message = refuse()

        private fun refuse(): Nothing = throw TelegramApiException("refused on purpose")
    }

    // a message with nothing but its chat and id, as is left of an old one a button was pressed under
    private class TestCommand : BotCommand(
        MessageContext(
            RefusingSender,
            Update().apply { message = Message.builder().chat(Chat.builder().id(5L).type("private").build()).messageId(7).build() },
            ""
        ),
        userId = 5,
        languageCode = "en"
    ) {
        override suspend fun run() = Unit

        fun album() = replyToMessageWithMediaGroup(List(2) { InputMediaPhoto("https://example.com/$it.jpg") })
        fun video() = replyToMessageWithVideo(File("clip.mp4"), "clip.mp4", "caption")
    }

    @Test
    fun `what telegram refuses is reported as not sent instead of failing the command`() {
        val command = TestCommand()

        assertNull(command.replyToMessage("text"))
        assertFalse(command.album())
        assertFalse(command.video())
    }
}
