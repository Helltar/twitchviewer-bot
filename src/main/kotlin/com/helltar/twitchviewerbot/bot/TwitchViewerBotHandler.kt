package com.helltar.twitchviewerbot.bot

import com.annimon.tgbotsmodule.BotHandler
import com.annimon.tgbotsmodule.BotModuleOptions
import com.annimon.tgbotsmodule.commands.CommandRegistry
import com.annimon.tgbotsmodule.commands.SimpleCommand
import com.annimon.tgbotsmodule.commands.authority.SimpleAuthority
import com.annimon.tgbotsmodule.commands.context.MessageContext
import com.helltar.twitchviewerbot.bot.CommandExecutor.cancelJobs
import com.helltar.twitchviewerbot.bot.CommandExecutor.executeCommand
import com.helltar.twitchviewerbot.commands.info.AboutCommand
import com.helltar.twitchviewerbot.commands.info.HelpCommand
import com.helltar.twitchviewerbot.commands.info.StartCommand
import com.helltar.twitchviewerbot.commands.twitch.AddCommand
import com.helltar.twitchviewerbot.commands.twitch.ClipCommand
import com.helltar.twitchviewerbot.commands.twitch.ListCommand
import com.helltar.twitchviewerbot.commands.twitch.ScreenshotCommand
import com.helltar.twitchviewerbot.commands.twitch.menu.MenuHandler
import com.helltar.twitchviewerbot.coroutines.runCatchingPreservingCancellation
import com.helltar.twitchviewerbot.database.dao.usersDao
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient
import org.telegram.telegrambots.longpolling.util.TelegramOkHttpClientFactory
import org.telegram.telegrambots.meta.api.methods.botapimethods.BotApiMethod
import org.telegram.telegrambots.meta.api.methods.send.SendAudio
import org.telegram.telegrambots.meta.api.methods.send.SendMediaGroup
import org.telegram.telegrambots.meta.api.methods.send.SendPhoto
import org.telegram.telegrambots.meta.api.methods.send.SendVideo
import org.telegram.telegrambots.meta.api.objects.Update
import org.telegram.telegrambots.meta.api.objects.chatmember.ChatMemberUpdated
import org.telegram.telegrambots.meta.api.objects.message.Message
import java.util.concurrent.CompletableFuture

class TwitchViewerBotHandler(
    botToken: String,
    private val dependencies: BotDependencies
) : BotHandler(BotModuleOptions.createDefault(botToken)) {

    private companion object {
        const val STATUS_MEMBER = "member"
        const val STATUS_KICKED = "kicked"
        val log = KotlinLogging.logger {}
    }

    // one at a time, in the order they came: a block and an unblock right after it must not swap places
    private val memberships = Channel<ChatMemberUpdated>(Channel.UNLIMITED)

    // the library's own client gives up on an answer after 10 seconds and sends 5 requests at a time. telegram may
    // take longer over a clip of 50 MB, which would be reported as failed and arrive all the same, and a few
    // uploads would hold up every other message. this is the client the polling uses, with 100 seconds and 100
    private val uploads = OkHttpTelegramClient(TelegramOkHttpClientFactory.DefaultOkHttpClientCreator().get(), botToken)

    private val authority = SimpleAuthority(dependencies.settings.creatorId)
    private val commandRegistry = CommandRegistry(dependencies.settings.username, authority)

    init {
        commandRegistry.run {
            register(SimpleCommand("/add") { executeCommand(AddCommand(botContext(it))) })
            register(SimpleCommand("/clip") { executeCommand(ClipCommand(botContext(it)), RequestKey.unique(RequestKey.CLIP)) })
            register(SimpleCommand("/list") { executeCommand(ListCommand(botContext(it))) })
            register(SimpleCommand("/screenshot") { executeCommand(ScreenshotCommand(botContext(it)), RequestKey.SCREENSHOT) })
            register(SimpleCommand("/cancel") { cancelJobs(it) })

            register(SimpleCommand("/start") { executeCommand(StartCommand(it)) })
            register(SimpleCommand("/about") { executeCommand(AboutCommand(it)) })
            register(SimpleCommand("/help") { executeCommand(HelpCommand(it)) })

            registerBundle(MenuHandler(dependencies))
        }

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (update in memberships)
                runCatchingPreservingCancellation { onMyChatMember(update) }
                    .onFailure { log.error(it) { "could not record the private chat of ${update.from.id}" } }
        }
    }

    override fun onUpdate(update: Update): BotApiMethod<*>? {
        if (update.hasMyChatMember())
            memberships.trySend(update.myChatMember)

        commandRegistry.handleUpdate(this, update)
        return null
    }

    // telegram reports a user blocking the bot in private, or unblocking it, as a change of the bot's membership
    private suspend fun onMyChatMember(update: ChatMemberUpdated) {
        if (!update.chat.isUserChat)
            return

        val user = update.from

        when (update.newChatMember.status) {
            STATUS_MEMBER -> usersDao.upsert(user, privateChat = true)
            STATUS_KICKED -> usersDao.setPrivateChatOpen(user.id, false)
        }
    }

    // the blocking calls go through these too
    override fun executeAsync(method: SendVideo): CompletableFuture<Message> = uploads.executeAsync(method)
    override fun executeAsync(method: SendAudio): CompletableFuture<Message> = uploads.executeAsync(method)
    override fun executeAsync(method: SendPhoto): CompletableFuture<Message> = uploads.executeAsync(method)
    override fun executeAsync(method: SendMediaGroup): CompletableFuture<List<Message>> = uploads.executeAsync(method)

    private fun botContext(ctx: MessageContext) =
        BotContext(ctx, dependencies, Actor(ctx.user().id, ctx.user().languageCode))
}
