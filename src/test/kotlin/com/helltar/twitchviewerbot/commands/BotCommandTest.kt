package com.helltar.twitchviewerbot.commands

import com.annimon.tgbotsmodule.commands.context.MessageContext
import com.annimon.tgbotsmodule.services.CommonAbsSender
import com.sun.net.httpserver.HttpServer
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient
import org.telegram.telegrambots.meta.TelegramUrl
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
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertNull

class BotCommandTest {

    private object RefusingSender : CommonAbsSender("1:token") {
        override fun <T : Serializable, M : BotApiMethod<T>> execute(method: M): T = refuse()
        override fun execute(method: SendMediaGroup): List<Message> = refuse()
        override fun execute(method: SendVideo): Message = refuse()

        private fun refuse(): Nothing = throw TelegramApiException("refused on purpose")
    }

    /** The real client in front of a server that keeps the body of the request. */
    private class RecordingSender : CommonAbsSender("1:token") {

        var body = ""
            private set

        override fun execute(method: SendMediaGroup): List<Message> {
            val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)

            server.createContext("/") {
                body = it.requestBody.readBytes().decodeToString()
                it.sendResponseHeaders(400, -1)
                it.close()
            }

            server.start()

            try {
                val url = TelegramUrl.builder().schema("http").host(server.address.hostString).port(server.address.port).testServer(false).build()
                return OkHttpTelegramClient("1:token", url).execute(method)
            } finally {
                server.stop(0)
            }
        }
    }

    // a message with nothing but its chat and id, as is left of an old one a button was pressed under
    private class TestCommand(sender: CommonAbsSender = RefusingSender) : BotCommand(
        MessageContext(
            sender,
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

    // telegrambots once turned one of the reply settings into a request for paid broadcasting
    @Test
    fun `an album asks for a reply and for nothing paid`() {
        val sender = RecordingSender()
        TestCommand(sender).album()

        assertContains(sender.body, "name=\"reply_to_message_id\"\r\n\r\n7\r\n")
        assertContains(sender.body, "name=\"allow_sending_without_reply\"\r\n\r\ntrue\r\n")
        assertFalse("allow_paid_broadcast" in sender.body, sender.body)
    }
}
