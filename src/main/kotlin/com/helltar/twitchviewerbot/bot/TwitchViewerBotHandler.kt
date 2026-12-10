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
import com.helltar.twitchviewerbot.database.dao.usersDao
import org.telegram.telegrambots.meta.api.methods.botapimethods.BotApiMethod
import org.telegram.telegrambots.meta.api.objects.Update
import org.telegram.telegrambots.meta.api.objects.chatmember.ChatMemberUpdated

class TwitchViewerBotHandler(
    botModuleOptions: BotModuleOptions,
    private val dependencies: BotDependencies
) : BotHandler(botModuleOptions) {

    private companion object {
        const val STATUS_MEMBER = "member"
        const val STATUS_KICKED = "kicked"
    }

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
    }

    override fun onUpdate(update: Update): BotApiMethod<*>? {
        if (update.hasMyChatMember())
            onMyChatMember(update.myChatMember)

        commandRegistry.handleUpdate(this, update)
        return null
    }

    // telegram reports a user blocking the bot in private, or unblocking it, as a change of the bot's membership
    private fun onMyChatMember(update: ChatMemberUpdated) {
        if (!update.chat.isUserChat)
            return

        val user = update.from

        val open =
            when (update.newChatMember.status) {
                STATUS_MEMBER -> true
                STATUS_KICKED -> false
                else -> return
            }

        CommandExecutor.tryLaunch(RequestKey.unique("chat_member")) {
            if (open)
                usersDao.upsert(user, privateChat = true)
            else
                usersDao.setPrivateChatOpen(user.id, false)
        }
    }

    private fun botContext(ctx: MessageContext) =
        BotContext(ctx, dependencies, Actor(ctx.user().id, ctx.user().languageCode))
}
